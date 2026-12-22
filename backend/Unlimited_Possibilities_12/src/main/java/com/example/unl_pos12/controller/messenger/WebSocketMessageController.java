package com.example.unl_pos12.controller.messenger;

import com.example.unl_pos12.model.messenger.*;
import com.example.unl_pos12.repo.ChatRepository;
import com.example.unl_pos12.repo.PublicKeyHistoryRepository;
import com.example.unl_pos12.service.MessageService;
import com.example.unl_pos12.service.UserService;
import com.example.unl_pos12.service.WebSocketService;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.stereotype.Controller;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Controller
public class WebSocketMessageController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.example.unl_pos12.service.AuthzService authz;
    @org.springframework.beans.factory.annotation.Autowired
    private com.example.unl_pos12.service.ChatMemberService chatMembers;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.unl_pos12.service.PushService pushService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.example.unl_pos12.repo.UserRepository userRepository;
    @Autowired
    private MessageService messageService;
    @Autowired
    private ChatRepository chatRepository;
    @Autowired
    private UserService userService;
    @Autowired
    private WebSocketService webSocketService;
    @Autowired
    private PublicKeyHistoryRepository publicKeyHistoryRepository; // [ADD]

    private static final long OFFLINE_TIMEOUT = 20_000; // 20 секунд

    @Autowired
    private com.example.unl_pos12.service.OnlineSessions onlineSessions;

    @PostConstruct
    public void init() {
        startHeartbeatCheck(); // Запускаем проверку таймаута при старте
    }

    @MessageMapping("/sendMessage/chat/{chatId}")
    @SendTo("/topic/chat/{chatId}/messages")
    public Message sendMessage(@DestinationVariable String chatId, Message message) {
        System.out.println("Working method sendMessage...");
        System.out.println("Received message object: " + message);
        System.out.println("chatId: " + chatId);
        System.out.println("Received clientMessageId: " + message.getClientMessageId());
        // В журнал — только длина: логи Railway хранятся отдельно от базы и
        // доступны всем, кто войдёт в аккаунт, а это второй экземпляр переписки
        System.out.println("Received message: length=" + (message.getContent() != null ? message.getContent().length() : 0) +
                ", messageType=" + message.getMessageType() +
                ", from user: " + (message.getSender() != null ? message.getSender().getUsername() : "null"));
        System.out.println("Message from chat: " + message.getChat());
        System.out.println("Message from chatName: " + message.getChat().getName());
        System.out.println("Message from chat id: " + (message.getChat() != null
                ? message.getChat().getId() : "null"));

        // Проверка chatId
        if (message.getChat() != null && message.getChat().getId() != null) {
            Chat chat = chatRepository.findById(message.getChat().getId())
                    .orElseThrow(() -> new RuntimeException("Chat not found"));
            message.setChat(chat);
        } else {
            throw new RuntimeException("Chat ID is missing");
        }

        // Проверка для секретных чатов
        if (message.getChat().getIsSecret() != null && message.getChat().getIsSecret()) {
            if ("text".equals(message.getMessageType())) {
                if (message.getEncryptedContent() == null || message.getNonce() == null) {
                    throw new RuntimeException("Encrypted content or nonce is missing for secret chat text message");
                }
                // Установка publicKeyId для текстовых сообщений
                PublicKeyHistory publicKeyHistory = publicKeyHistoryRepository.findByUserIdAndValidUntilIsNull(message.getSender().getId());
                if (publicKeyHistory != null) {
                    message.setPublicKeyId(publicKeyHistory.getId());
                    System.out.println("Set publicKeyId: " + publicKeyHistory.getId() + " for text message from userId: " + message.getSender().getId());
                } else {
                    System.out.println("No active public key found for senderId: " + message.getSender().getId());
                }
                message.setContent(null);
                message.setTranslatedContent(null);
                message.setTranscribedContent(null);
            } else if ("file".equals(message.getMessageType()) || "audio".equals(message.getMessageType())
                    || "video".equals(message.getMessageType())) {
                // Видео идёт тем же путём, что файл и голосовое: сам ролик
                // зашифрован, сведения о нём — тоже.
                if (message.getEncryptedContent() == null || message.getNonce() == null) {
                    throw new RuntimeException("Encrypted content or nonce is missing for secret chat file/audio message");
                }
                PublicKeyHistory publicKeyHistory = publicKeyHistoryRepository.findByUserIdAndValidUntilIsNull(message.getSender().getId());
                if (publicKeyHistory != null) {
                    message.setPublicKeyId(publicKeyHistory.getId());
                    System.out.println("Set publicKeyId: " + publicKeyHistory.getId() + " for file/audio message from userId: " + message.getSender().getId());
                } else {
                    System.out.println("No active public key found for senderId: " + message.getSender().getId());
                }
                message.setContent(null);
                message.setTranslatedContent(null);
                message.setTranscribedContent(null);
                message.setFileUrl(null); // Очищаем fileUrl, так как он зашифрован в encryptedContent
            } else {
                throw new RuntimeException("Invalid message type for secret chat: " + message.getMessageType());
            }
        } else {
            message.setEncryptedContent(null);
            message.setNonce(null);
            if (message.getContent() == null && message.getFileUrl() == null) {
                throw new RuntimeException("Content or fileUrl is required for non-secret chat");
            }
        }

        message.setDelivered_status(true); // Устанавливаем статус доставки
        message.setTimestamp(ZonedDateTime.now()); // [ADD] Установка timestamp для нового сообщения
        Message saved = messageService.saveMessage(message, null); // file = null, так как клиент отправляет fileUrl
        joinPublicGroupOnWrite(saved);
        pushToChatMembers(saved);
        return saved;
    }

    /**
     * Push всем участникам чата, кроме отправителя.
     *
     * Раньше push зависел от того, что клиент сам вызовет /api/messages/notify:
     * веб-версия делала это через три секунды, разыскивая своё сообщение по
     * тексту, и при повторе того же текста уведомление не уходило вовсе.
     * Теперь сервер шлёт push в момент сохранения — это единственная точка,
     * через которую проходят сообщения всех клиентов.
     *
     * Текста сообщения в push нет: только имя отправителя и id чата.
     */
    /**
     * Человек ответил в публичной группе — значит, он в ней состоит.
     * Без этого он читал бы её из общего списка, но числился посторонним: не
     * получал бы push и пропал бы из списка участников.
     */
    private void joinPublicGroupOnWrite(Message saved) {
        if (saved == null || saved.getChat() == null || saved.getSender() == null) return;
        try {
            chatMembers.joinPublicOnWrite(saved.getChat(), saved.getSender().getId());
        } catch (Exception e) {
            System.out.println("joinPublicGroupOnWrite error: " + e.getMessage());
        }
    }

    /** Короткая выжимка сообщения для уведомления. */
    private String shortPreview(Message saved) {
        String type = saved.getMessageType();
        if ("audio".equalsIgnoreCase(type)) return "Voice message";
        if ("video".equalsIgnoreCase(type)) {
            // Запись экрана и ролик с камеры различаем по имени файла:
            // подписать «Видео» там, где показывали экран, значит сбить с толку.
            String адрес = saved.getFileUrl();
            return адрес != null && адрес.contains("screen_") ? "Screen recording" : "Video message";
        }
        String text = saved.getContent();
        if (text == null || text.isBlank()) {
            if ("file".equalsIgnoreCase(type)) {
                String url = saved.getFileUrl();
                boolean image = url != null && url.toLowerCase().matches(".*\\.(jpg|jpeg|png|gif|webp)$");
                return image ? "Photo" : "File";
            }
            return "New message";
        }
        text = text.trim();
        return text.length() > 120 ? text.substring(0, 120) + "…" : text;
    }

    private void pushToChatMembers(Message saved) {
        if (pushService == null || saved == null || saved.getChat() == null) return;
        try {
            Long chatId = saved.getChat().getId();
            Long senderId = saved.getSender() != null ? saved.getSender().getId() : null;
            boolean secret = Boolean.TRUE.equals(saved.getChat().getIsSecret());
            // Группа или переписка вдвоём — по тому же правилу, что в ChatController.
            // Без этого признака клиент по нажатию открывал чат вдвоём с номером
            // группы и показывал пустоту вместо переписки.
            boolean group = !saved.getChat().isPrivate() && !secret;
            // В уведомлении человек подписан так, как сам себя назвал
            String senderName = saved.getSender() != null ? saved.getSender().getVisibleName() : "Messenger UP12";

            java.util.Map<String, String> data = new java.util.HashMap<>();
            data.put("chatId", String.valueOf(chatId));
            data.put("senderId", String.valueOf(senderId));
            data.put("secret", String.valueOf(secret));
            data.put("group", String.valueOf(group));
            data.put("senderName", senderName);

            // Получатели: для чата на двоих — связь privateChats, для группы —
            // таблица участников. Раньше искали только по privateChats, и
            // групповые сообщения не вызывали push вовсе.
            java.util.Set<Long> recipients = new java.util.LinkedHashSet<>();
            for (com.example.unl_pos12.model.messenger.User member : userRepository.findMembersOfChat(chatId)) {
                recipients.add(member.getId());
            }
            for (com.example.unl_pos12.model.messenger.ChatMember member : chatMembers.members(chatId)) {
                recipients.add(member.getUserId());
            }
            // Текст сообщения кладём в push, а дальше каждое устройство
            // получает его или общую подпись — смотря как решил владелец.
            // Секретной переписки это не касается: её текста у сервера нет,
            // в базе лежат зашифрованные байты, прочитать их некому.
            String preview = secret ? "New secret message" : shortPreview(saved);
            // В группе сверху стоит название группы, а имя отправителя уходит
            // в строку текста: иначе по уведомлению не отличить письмо лично
            // тебе от письма в общий чат — видно одно имя и больше ничего.
            String chatName = saved.getChat().getName();
            boolean named = group && chatName != null && !chatName.isBlank();
            String pushTitle = named ? chatName : senderName;
            String pushBody = group ? senderName + ": " + preview : preview;
            for (Long recipient : recipients) {
                if (senderId != null && senderId.equals(recipient)) continue; // себе не шлём
                pushService.sendToUser(recipient, pushTitle, pushBody, data);
            }
        } catch (Exception e) {
            System.out.println("pushToChatMembers error: " + e.getMessage());
        }
    }

    @MessageMapping("/editMessage/{chatId}")
    @SendTo("/topic/chat/{chatId}/messages")
    public Message editMessage(@DestinationVariable String chatId, Message message,
                               org.springframework.messaging.simp.SimpMessageHeaderAccessor headers) {
        System.out.println("Editing message: " + message.getId());
        if (!mayChangeMessage(headers, message.getId(), "editMessage")) return null;
        return messageService.updateMessage(message); // Обновляем сообщение в базе данных
    }

    /**
     * Своё ли это сообщение. Перехватчик STOMP проверяет только членство в чате,
     * то есть в групповом чате пропускает всех, а в чате на двоих разрешил бы
     * собеседнику править мои сообщения. REST-путь уже закрыт, закрываем и этот.
     */
    private boolean mayChangeMessage(org.springframework.messaging.simp.SimpMessageHeaderAccessor headers,
                                     Long messageId, String what) {
        Long me = null;
        if (headers != null && headers.getSessionAttributes() != null) {
            Object v = headers.getSessionAttributes()
                    .get(com.example.unl_pos12.config.messenger.StompAuthInterceptor.ATTR_USER_ID);
            if (v instanceof Long) me = (Long) v;
        }
        if (authz.isMessageAuthor(me, messageId)) return true;
        System.out.println("WS-AUTHZ-DENY " + what + " user=" + me + " message=" + messageId);
        return !authz.isEnforcing(); // в режиме наблюдения только пишем в лог
    }

    /** Удаление: своё везде, чужое — в переписке вдвоём (как в телеграме). */
    private boolean mayDeleteMessage(org.springframework.messaging.simp.SimpMessageHeaderAccessor headers,
                                     Long messageId) {
        Long me = null;
        if (headers != null && headers.getSessionAttributes() != null) {
            Object v = headers.getSessionAttributes()
                    .get(com.example.unl_pos12.config.messenger.StompAuthInterceptor.ATTR_USER_ID);
            if (v instanceof Long) me = (Long) v;
        }
        if (authz.mayDeleteMessage(me, messageId)) return true;
        System.out.println("WS-AUTHZ-DENY deleteMessage user=" + me + " message=" + messageId);
        return !authz.isEnforcing();
    }

    @MessageMapping("/deleteMessage/{chatId}")
    @SendTo("/topic/chat/{chatId}/messages") // Замените на правильную тему
    public Message deleteMessage(@DestinationVariable String chatId, Long id,
                                 org.springframework.messaging.simp.SimpMessageHeaderAccessor headers) {
        if (!mayDeleteMessage(headers, id)) return null;
        messageService.deleteMessage(id);
        Message deletedMessage = new Message();
        deletedMessage.setId(id);
        deletedMessage.setContent("Message deleted");
        return deletedMessage; // Возвращаем сообщение о удалении
    }

    // Обработчик для статуса прочтения...
    @MessageMapping("/readMessage/{chatId}")
    @SendTo("/topic/chat/{chatId}/messages")
    public Message readMessage(@DestinationVariable String chatId, Long messageId) {
        // Обновите статус прочтения сообщения в базе данных, если необходимо
        System.out.println("Marking message as read: " + messageId);
        Message message = messageService.markAsRead(messageId);
        return message;
    }

    @MessageMapping("/heartbeat")
    public void handleHeartbeat(@Payload HeartbeatMessage message,
                                org.springframework.messaging.simp.SimpMessageHeaderAccessor headers) {
        Long userId = message.getUserId();
        System.out.println("Received heartbeat for userId: " + userId);
        boolean wasOnline = userService.isUserOnline(userId);
        // Привязываем соединение к человеку: пока оно живо, он в сети, даже
        // если отметки времени запаздывают (браузер придерживает таймеры во
        // вкладке, которая не на виду).
        onlineSessions.пришёл(headers != null ? headers.getSessionId() : null, userId);
        userService.updateHeartbeat(userId); // Обновляем lastHeartbeat
        userService.setUserOnline(userId, true); // Устанавливаем онлайн
        if (!wasOnline) {
            webSocketService.sendUserStatusUpdate(userId, true); // Отправляем при смене статуса
        }
    }

    @MessageMapping("/requestUserStatus")
    public void handleRequestUserStatus(@Payload Map<String, Long> payload) {
        Long userId = payload.get("userId");
        if (userId != null) {
            try {
                boolean isOnline = userService.getUserById(userId).isOnline();
                webSocketService.sendUserStatusUpdate(userId, isOnline);
                System.out.println("Requested status for userId: " + userId + ", online: " + isOnline);
            } catch (RuntimeException e) {
                System.err.println("User not found for userId: " + userId);
            }
        } else {
            System.err.println("Invalid userId in requestUserStatus payload");
        }
    }

    @MessageMapping("/setOnline")
    public void handleSetOnline(@Payload HeartbeatMessage message,
                                org.springframework.messaging.simp.SimpMessageHeaderAccessor headers) {
        Long userId = message.getUserId();
        System.out.println("Received setOnline for userId: " + userId);
        boolean wasOnline = userService.isUserOnline(userId);
        onlineSessions.пришёл(headers != null ? headers.getSessionId() : null, userId);
        userService.setUserOnline(userId, true); // Устанавливаем онлайн и lastHeartbeat
        if (!wasOnline) {
            webSocketService.sendUserStatusUpdate(userId, true);
        }
    }

    @MessageMapping("/setOffline")
    public void handleSetOffline(@Payload HeartbeatMessage message) {
        Long userId = message.getUserId();
        System.out.println("Received setOffline for userId: " + userId);
        boolean wasOnline = userService.isUserOnline(userId);
        userService.setUserOnline(userId, false); // Устанавливаем оффлайн и сбрасываем lastHeartbeat
        if (wasOnline) {
            webSocketService.sendUserStatusUpdate(userId, false);
        }
    }

    private void startHeartbeatCheck() {
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
        scheduler.scheduleAtFixedRate(() -> {
            long currentTime = System.currentTimeMillis();
            List<User> onlineUsers = userService.getOnlineUsers();
            for (User user : onlineUsers) {
                // Живое соединение — главное свидетельство: отметки времени
                // могут запаздывать, а человек при этом здесь.
                if (onlineSessions.наСвязи(user.getId())) continue;
                Long lastHeartbeat = user.getLastHeartbeat();
                if (lastHeartbeat != null && currentTime - lastHeartbeat > OFFLINE_TIMEOUT) {
                    System.out.println("User " + user.getId() + " timed out, setting offline");
                    boolean wasOnline = userService.isUserOnline(user.getId());
                    userService.setUserOnline(user.getId(), false);
                    if (wasOnline) {
                        webSocketService.sendUserStatusUpdate(user.getId(), false);
                    }
                }
            }
        }, 5, 5, TimeUnit.SECONDS); // Проверяем каждые 5 секунд
    }

    @MessageMapping("/typing/{chatId}")
    @SendTo("/topic/chat/{chatId}/typing")
    public Message handleTyping(
            @DestinationVariable String chatId,
            @Payload Message typingMessage) {

        System.out.println("Received typing event in chat " + chatId +
                " from user: " + (typingMessage.getSender() != null ? typingMessage.getSender().getUsername() : "unknown") +
                ", type: " + typingMessage.getMessageType());

        // Минимальная валидация
        if (typingMessage.getSender() == null || typingMessage.getSender().getId() == null) {
            System.out.println("Typing ignored: sender missing");
            return null; // или можно бросить исключение, но лучше просто игнорировать
        }

        if (!"TYPING".equals(typingMessage.getMessageType()) &&
                !"STOP_TYPING".equals(typingMessage.getMessageType())) {
            System.out.println("Invalid typing messageType: " + typingMessage.getMessageType());
            return null;
        }

        // Не сохраняем в базу — это временное событие
        // Просто возвращаем объект дальше — он уйдёт всем подписчикам
        typingMessage.setTimestamp(ZonedDateTime.now());
        typingMessage.setDelivered_status(true); // опционально

        return typingMessage;
    }
}
