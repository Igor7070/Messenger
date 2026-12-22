package com.example.unl_pos12.service;

import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Кто сейчас на связи — по живым соединениям, а не по отметкам времени.
 *
 * Прежде «в сети» держалось на сердцебиении: клиент слал отметку раз в
 * десять секунд, и если две подряд не доходили, человек считался ушедшим.
 * В вебе это ломалось дважды. Браузер придерживает таймеры во вкладке,
 * которая не на виду, — отметки начинали приходить раз в минуту, и человек
 * то пропадал, то возвращался. А сам веб-клиент объявлял себя ушедшим,
 * стоило окну потерять внимание: посмотреть на телефон — и ты уже «offline»,
 * хотя вкладка открыта и переписка на экране.
 *
 * Теперь считаем просто: пока есть хоть одно живое соединение этого
 * человека — он в сети. Оборвалось последнее (вкладку закрыли, связь
 * пропала) — ушёл. Сердцебиение остаётся запасной страховкой.
 */
@Service
public class OnlineSessions {

    private final Map<String, Long> поСессии = new ConcurrentHashMap<>();
    private final Map<Long, Set<String>> сессииЧеловека = new ConcurrentHashMap<>();

    /** Связать соединение с человеком. true — если он только что появился. */
    public boolean пришёл(String sessionId, Long userId) {
        if (sessionId == null || userId == null) return false;
        Long прежний = поСессии.put(sessionId, userId);
        if (прежний != null && !прежний.equals(userId)) убрать(прежний, sessionId);
        Set<String> его = сессииЧеловека.computeIfAbsent(userId,
                к -> ConcurrentHashMap.newKeySet());
        boolean былПуст = его.isEmpty();
        его.add(sessionId);
        return былПуст;
    }

    /** Соединение оборвалось. Вернёт номер человека, если это было последнее. */
    public Long ушёл(String sessionId) {
        if (sessionId == null) return null;
        Long кто = поСессии.remove(sessionId);
        if (кто == null) return null;
        return убрать(кто, sessionId) ? кто : null;
    }

    private boolean убрать(Long userId, String sessionId) {
        Set<String> его = сессииЧеловека.get(userId);
        if (его == null) return false;
        его.remove(sessionId);
        if (его.isEmpty()) {
            сессииЧеловека.remove(userId);
            return true;
        }
        return false;
    }

    /** Есть ли у человека хоть одно живое соединение. */
    public boolean наСвязи(Long userId) {
        if (userId == null) return false;
        Set<String> его = сессииЧеловека.get(userId);
        return его != null && !его.isEmpty();
    }
}
