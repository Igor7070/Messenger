import React, { createContext, useState, useContext, useEffect } from 'react';
import { requestPermission } from '../desktopNotifications';
import { enableWebPush } from '../webPush';

const UserInteractionContext = createContext();

export const UserInteractionProvider = ({ children }) => {
    const [userInteracted, setUserInteracted] = useState(() => {
        // Загружаем состояние из localStorage
        const saved = localStorage.getItem('userInteracted');
        return saved === 'true'; // Если сохраненное значение 'true', то возвращаем true
    });

    const handleInteraction = () => {
        setUserInteracted(true);
        // Браузер разрешает спрашивать про уведомления только в ответ на действие
        // пользователя — этот обработчик как раз им и вызывается
        requestPermission().then(() => {
            // Разрешили — тут же подписываем браузер на push: иначе уведомления
            // появились бы только после следующего входа в аккаунт
            const userId = localStorage.getItem('userId');
            if (userId) enableWebPush(userId);
        });
    };

    // Сохраняем состояние в localStorage при изменении
    useEffect(() => {
        localStorage.setItem('userInteracted', userInteracted);
    }, [userInteracted]);

    return (
        <UserInteractionContext.Provider value={{ userInteracted, handleInteraction }}>
            {children}
        </UserInteractionContext.Provider>
    );
};

export const useUserInteraction = () => {
    return useContext(UserInteractionContext);
};