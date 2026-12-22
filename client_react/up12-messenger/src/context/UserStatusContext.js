import React, { createContext, useContext, useEffect, useRef, useState } from 'react';
import { stompAuthHeaders } from '../authToken';
import { Client } from '@stomp/stompjs';

const UserStatusContext = createContext();

export const UserStatusProvider = ({ children }) => {
  const [usersStatus, setUsersStatus] = useState({});
  /* Чьё состояние нам важно знать: собеседник открытой переписки, участники
     группы. Сервер объявляет перемену, но не нынешнее положение дел, поэтому
     про них мы спрашиваем сами — при входе и заново после каждого обрыва. */
  const кемИнтересуемся = useRef(new Set());
  const тактов = useRef(0);
  const stompClientRef = useRef(null);
  const heartbeatIntervalRef = useRef(null);
  const isTabActiveRef = useRef(true);
  const userIdRef = useRef(null);
  const usernameRef = useRef('');

  const initializeWebSocket = (userId, username) => {
    console.log('initializeWebSocket: userId=', userId, 'username=', username);
    if (!userId) {
      console.log('No userId, skipping WebSocket initialization');
      return;
    }

    userIdRef.current = userId;
    usernameRef.current = username;

    if (stompClientRef.current && stompClientRef.current.connected) {
      console.log('WebSocket already connected');
      return;
    }

    const client = new Client({
      connectHeaders: stompAuthHeaders(),
      brokerURL: 'wss://unlimitedpossibilities12.org/ws/websocket',
      reconnectDelay: 5000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      onConnect: () => {
        console.log(`STOMP connected for userId: ${userId}`);
        stompClientRef.current = client;

        client.subscribe('/topic/users/status', (message) => {
          try {
            const payload = JSON.parse(message.body);
            console.log('Received status update:', payload);
            setUsersStatus((prev) => ({
              ...prev,
              [payload.userId]: { username: payload.username, online: payload.online },
            }));
            console.log(`Status update: userId=${payload.userId}, username=${payload.username}, online=${payload.online}`);
          } catch (error) {
            console.error('Error parsing status message:', error, message.body);
          }
        });

        startHeartbeat();
        sendOnlineStatus();
        // Связь поднялась (впервые или после обрыва) — переспрашиваем про всех,
        // кем интересуемся: перемены, что были без нас, мимо нас и прошли.
        спроситьПроВсех();
      },
      onStompError: (error) => {
        console.error('STOMP error:', error);
      },
      onWebSocketClose: () => {
        console.log(`WebSocket closed for userId: ${userId}`);
        stopHeartbeat();
      },
      onWebSocketError: (error) => {
        console.error('WebSocket error:', error);
      },
    });

    console.log('Activating STOMP client...');
    client.activate();
  };

  const disconnectWebSocket = () => {
    stopHeartbeat();
    if (stompClientRef.current && stompClientRef.current.connected) {
      sendOfflineStatus();
      stompClientRef.current.deactivate();
    }
    stompClientRef.current = null;
    userIdRef.current = null;
    usernameRef.current = '';
    console.log('WebSocket disconnected');
  };

  const sendHeartbeat = () => {
    if (stompClientRef.current && stompClientRef.current.connected && userIdRef.current) {
      const message = { userId: userIdRef.current, username: usernameRef.current };
      stompClientRef.current.publish({
        destination: '/app/heartbeat',
        body: JSON.stringify(message),
      });
      console.log(`Heartbeat sent for userId: ${userIdRef.current}, username: ${usernameRef.current}`);
    } else {
      console.log('Cannot send heartbeat: STOMP client not connected or no userId');
    }
  };

  const startHeartbeat = () => {
    if (!heartbeatIntervalRef.current) {
      /*
       * Бьём сердцем, пока вкладка открыта, — а не пока она в руках.
       *
       * Прежде стоило окну потерять внимание, как веб объявлял себя ушедшим:
       * посмотреть на телефон — и там ты уже «offline», хотя вкладка открыта
       * и переписка на экране. Телефон ведёт себя иначе: его служба шлёт
       * отметки и из-за спины других приложений. Теперь так же и здесь, а
       * уход виден серверу по обрыву соединения.
       */
      heartbeatIntervalRef.current = setInterval(() => {
        sendHeartbeat();
        sendOnlineStatus();
        // Переспрашиваем про всех раз в полминуты: вдруг весть о перемене
        // мимо нас прошла. Чаще незачем — в списках людей бывает много.
        тактов.current += 1;
        if (тактов.current % 3 === 0) спроситьПроВсех();
      }, 10000);
      console.log('Heartbeat started');
    }
  };

  const stopHeartbeat = () => {
    if (heartbeatIntervalRef.current) {
      clearInterval(heartbeatIntervalRef.current);
      heartbeatIntervalRef.current = null;
      console.log('Heartbeat stopped');
    }
  };

  /**
   * Спросить, в сети ли человек.
   *
   * Сервер шлёт в /topic/users/status только перемены: кто вошёл при нас, тот
   * и загорится. Про того, кто был в сети до нашего прихода, мы не узнаем
   * никогда — оттого зелёный кружок то был, то нет. Телефон про это
   * спрашивает давно, в вебе такого запроса не было вовсе.
   */
  const requestUserStatus = (userId) => {
    if (!userId) return;
    кемИнтересуемся.current.add(Number(userId));
    спросить(Number(userId));
  };

  const спросить = (userId) => {
    if (!stompClientRef.current || !stompClientRef.current.connected) return;
    stompClientRef.current.publish({
      destination: '/app/requestUserStatus',
      body: JSON.stringify({ userId }),
    });
  };

  const спроситьПроВсех = () => {
    кемИнтересуемся.current.forEach((кто) => спросить(кто));
  };

  const sendOnlineStatus = () => {
    if (stompClientRef.current && stompClientRef.current.connected && userIdRef.current) {
      const message = { userId: userIdRef.current, username: usernameRef.current };
      stompClientRef.current.publish({
        destination: '/app/setOnline',
        body: JSON.stringify(message),
      });
      console.log(`Online status sent for userId: ${userIdRef.current}, username: ${usernameRef.current}`);
    } else {
      console.log('Cannot send online status: STOMP client not connected or no userId');
    }
  };

  const sendOfflineStatus = () => {
    if (stompClientRef.current && stompClientRef.current.connected && userIdRef.current) {
      const message = { userId: userIdRef.current, username: usernameRef.current };
      stompClientRef.current.publish({
        destination: '/app/setOffline',
        body: JSON.stringify(message),
      });
      console.log(`Offline status sent for userId: ${userIdRef.current}, username: ${usernameRef.current}`);
    } else {
      console.log('Cannot send offline status: STOMP client not connected or no userId');
    }
  };

  useEffect(() => {
    /* Вернулись к вкладке — сразу напоминаем о себе и переспрашиваем про
       других: пока вкладка была в стороне, браузер придерживал таймеры. */
    const вернулись = () => {
      isTabActiveRef.current = !document.hidden;
      startHeartbeat();
      sendOnlineStatus();
      спроситьПроВсех();
    };

    /* Вкладку закрывают — говорим об уходе сразу, не дожидаясь, пока сервер
       заметит обрыв. */
    const уходим = () => {
      sendOfflineStatus();
    };

    document.addEventListener('visibilitychange', вернулись);
    window.addEventListener('focus', вернулись);
    window.addEventListener('pagehide', уходим);
    window.addEventListener('beforeunload', уходим);

    return () => {
      document.removeEventListener('visibilitychange', вернулись);
      window.removeEventListener('focus', вернулись);
      window.removeEventListener('pagehide', уходим);
      window.removeEventListener('beforeunload', уходим);
      stopHeartbeat();
      if (stompClientRef.current && stompClientRef.current.connected) {
        sendOfflineStatus();
        stompClientRef.current.deactivate();
      }
    };
  }, []);

  return (
    <UserStatusContext.Provider
      value={{
        usersStatus,
        requestUserStatus,
        initializeWebSocket,
        disconnectWebSocket,
        sendHeartbeat,
        sendOnlineStatus,
        sendOfflineStatus,
      }}
    >
      {children}
    </UserStatusContext.Provider>
  );
};

export const useUserStatusContext = () => {
  const context = useContext(UserStatusContext);
  if (!context) {
    throw new Error('useUserStatusContext must be used within a UserStatusProvider');
  }
  return context;
};