package com.example.unl_pos12.config.messenger;

import com.example.unl_pos12.service.OnlineSessions;
import com.example.unl_pos12.service.UserService;
import com.example.unl_pos12.service.WebSocketService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * Оборвалось соединение — возможно, человек ушёл.
 *
 * Прежде здесь брали имя из Principal, а его у нас нет: вход проверяет
 * перехватчик, и соединение остаётся безымянным. Выходило, что отбой не
 * снимал отметку «в сети» никогда, и держалась она только на сердцебиении.
 * Теперь соединение связано с человеком в OnlineSessions, и по его обрыву
 * видно, осталось ли у него хоть одно живое: у одного человека их бывает
 * несколько — вкладка, телефон, звонок.
 */
@Component
public class WebSocketEventListener {
    @Autowired
    private UserService userService;
    @Autowired
    private WebSocketService webSocketService;
    @Autowired
    private OnlineSessions onlineSessions;

    /**
     * Обрыв соединения: человек ушёл, если это было его последнее.
     *
     * Проверено на живом сервере 22 декабря 2026 года: приложение убили силой,
     * и весть «ушёл» разошлась через две секунды — не дожидаясь обхода, что
     * раз в пять секунд ищет умолкших дольше двадцати.
     */
    @EventListener
    public void onSessionDisconnect(SessionDisconnectEvent event) {
        String sessionId = StompHeaderAccessor.wrap(event.getMessage()).getSessionId();
        Long кто = onlineSessions.ушёл(sessionId);
        if (кто == null) return;   // соединение было не последним или ничьим
        try {
            boolean былВСети = userService.isUserOnline(кто);
            userService.setUserOnline(кто, false);
            if (былВСети) webSocketService.sendUserStatusUpdate(кто, false);
            System.out.println("Последнее соединение оборвалось, ушёл: " + кто);
        } catch (RuntimeException e) {
            System.err.println("Не вышло отметить уход для " + кто + ": " + e.getMessage());
        }
    }
}
