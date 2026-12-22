package com.example.unl_pos12.service;

import com.example.unl_pos12.model.messenger.FileMetadata;
import com.example.unl_pos12.model.messenger.Message;
import com.example.unl_pos12.model.messenger.PublicKeyHistory;
import com.example.unl_pos12.repo.FileMetadataRepository;
import com.example.unl_pos12.repo.MessageRepository;
import com.example.unl_pos12.repo.PublicKeyHistoryRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZonedDateTime;
import java.util.List;

@Service
public class MessageService {
    @Autowired
    private MessageRepository messageRepository;
    @Autowired
    private com.example.unl_pos12.repo.MessageTranslationRepository translationRepository;
    @Autowired
    private FileMetadataRepository fileMetadataRepository; // [ADD] Внедряем FileMetadataRepository
    @Autowired
    private PublicKeyHistoryRepository publicKeyHistoryRepository; // [CHANGE]
    @Autowired
    private WebSocketService webSocketService; // Добавляем зависимость для WebSocket

    public List<Message> getAllMessages() {
        return messageRepository.findAll();
    }

    public Message findById(Long id) {
        return messageRepository.findById(id).orElse(null);
    }

    public List<Message> findByContentAndSenderAndChat(String content, Long senderId, Long chatId) {
        return messageRepository.findByContentAndSenderIdAndChatId(content, senderId, chatId);
    }

    public Message saveMessage(Message message) {
        //message.setTimestamp(LocalDateTime.now()); // Устанавливаем временную метку
        message.setTimestamp(ZonedDateTime.now());
        System.out.println("Saving message: length=" + (message.getContent() != null ? message.getContent().length() : 0)
                + " for chatId: " + message.getChat().getId());
        return messageRepository.save(message);
    }

    public Message updateMessage(Message message) {
        return messageRepository.save(message);
    }

    /**
     * Подставить к сообщениям сведения об их вложениях.
     *
     * Иначе клиент спрашивает их по одному, перед каждой загрузкой файла,
     * и открытие тайной переписки растягивается на секунды.
     */
    public List<Message> сВложениями(List<Message> история) {
        if (история == null || история.isEmpty()) return история;
        java.util.List<Long> номера = new java.util.ArrayList<>();
        for (Message сообщение : история) {
            if (сообщение != null && сообщение.getId() != null) номера.add(сообщение.getId());
        }
        if (номера.isEmpty()) return история;
        /* Одним запросом на всю историю: по одному на вложение — это снова
           вереница походов в базу. */
        java.util.Map<Long, FileMetadata> поНомеру = new java.util.HashMap<>();
        for (FileMetadata сведения : fileMetadataRepository.findByMessageIdIn(номера)) {
            if (сведения != null && сведения.getMessage() != null) {
                поНомеру.put(сведения.getMessage().getId(), сведения);
            }
        }
        for (Message сообщение : история) {
            if (сообщение == null) continue;
            FileMetadata сведения = поНомеру.get(сообщение.getId());
            if (сведения == null) continue;
            сообщение.setFileNonce(сведения.getNonce());
            сообщение.setFilePublicKeyId(сведения.getPublicKeyId());
            /* У части вложений ссылки в самом сообщении нет — она только тут. */
            сообщение.setFileMetaUrl(сведения.getFileUrl());
        }
        return история;
    }

    /** Убрать сообщение только у одного — у остальных оно остаётся. */
    public void hideMessage(Long id, Long userId) {
        if (userId == null) return;
        Message message = messageRepository.findById(id).orElse(null);
        if (message == null) return;
        java.util.Set<String> кому = новыйНабор(message.getHiddenFor());
        кому.add(String.valueOf(userId));
        message.setHiddenFor(String.join(",", кому));
        messageRepository.save(message);
    }

    /** Скрыто ли сообщение от этого человека. */
    public static boolean скрытоОт(Message message, Long userId) {
        if (message == null || userId == null) return false;
        return новыйНабор(message.getHiddenFor()).contains(String.valueOf(userId));
    }

    /** История без того, что этот человек у себя убрал. */
    public static List<Message> безСкрытых(List<Message> история, Long userId) {
        if (история == null || userId == null) return история;
        List<Message> видимые = new java.util.ArrayList<>(история.size());
        for (Message m : история) {
            if (!скрытоОт(m, userId)) видимые.add(m);
        }
        return видимые;
    }

    private static java.util.Set<String> новыйНабор(String перечень) {
        java.util.Set<String> набор = new java.util.LinkedHashSet<>();
        if (перечень != null && !перечень.isBlank()) {
            for (String кусок : перечень.split(",")) {
                if (!кусок.isBlank()) набор.add(кусок.trim());
            }
        }
        return набор;
    }

    public void deleteMessage(Long id) {
        убратьВложения(findById(id));
        translationRepository.deleteByMessageId(id); // переводы живут отдельно — убираем вместе с сообщением
        messageRepository.deleteById(id);
    }

    /**
     * Снять с тома всё, что висело на сообщении.
     *
     * Удаляли прежде одну запись в базе, а файл оставался на томе навсегда:
     * ни из приложения, ни запросом его больше было не достать, а место он
     * занимал. Пересылки у нас нет, так что файл принадлежит ровно одному
     * сообщению и делить его не с кем.
     */
    void убратьВложения(Message сообщение) {
        if (сообщение == null) return;
        StoredFiles.убрать(сообщение.getFileUrl(), сообщение.getPreviewUrl());
        FileMetadata сведения = fileMetadataRepository.findByMessageId(сообщение.getId());
        if (сведения != null && сведения.getFileUrl() != null
                && !сведения.getFileUrl().equals(сообщение.getFileUrl())) {
            StoredFiles.убрать(сведения.getFileUrl());
        }
    }

    // Изменённый метод
    public Message saveMessage(Message message, MultipartFile file) {
        if (file != null && !file.isEmpty()) {
            String fileUrl = uploadFile(file);
            message.setFileUrl(fileUrl);
            // Если file передан, устанавливаем messageType и contentType
            if (message.getMessageType() == null) {
                String contentType = file.getContentType();
                if (file.getOriginalFilename().endsWith(".webm")) {
                    contentType = "audio/webm;codecs=opus"; // Переопределяем для .webm
                }
                message.setContentType(contentType); // Сохраняем contentType
                if (contentType != null && (contentType.equals("audio/mpeg") ||
                        contentType.equals("audio/wav") ||
                        contentType.equals("audio/webm") ||
                        contentType.equals("audio/webm;codecs=opus"))) {
                    message.setMessageType("audio");
                } else if (видеоли(contentType, file.getOriginalFilename())) {
                    // Видеосообщение с камеры и запись экрана: отдельный тип,
                    // иначе в ленте они выглядели бы вложенным файлом, который
                    // надо сперва скачать.
                    message.setMessageType("video");
                } else {
                    message.setMessageType("file");
                }
            }
        }

        message.setTimestamp(ZonedDateTime.now());

        // Проверка для секретных чатов
        if (message.getChat() != null && message.getChat().getIsSecret() != null && message.getChat().getIsSecret()) {
            if ("text".equals(message.getMessageType())) {
                if (message.getEncryptedContent() == null || message.getNonce() == null) {
                    throw new RuntimeException("Encrypted content or nonce is missing for secret chat");
                }
                message.setContent(null);
                message.setTranslatedContent(null);
                message.setTranscribedContent(null);
            } else if (!"audio".equals(message.getMessageType()) && !"file".equals(message.getMessageType())
                    && !"video".equals(message.getMessageType())) {
                throw new RuntimeException("Invalid message type for secret chat: " + message.getMessageType());
            }
        } else {
            message.setEncryptedContent(null);
            message.setNonce(null);
            if (message.getContent() == null && message.getFileUrl() == null) {
                throw new RuntimeException("Content or fileUrl is required for non-secret chat");
            }
        }

        System.out.println("Saving message: type=" + message.getMessageType() +
                ", content=" + message.getContent() +
                ", encryptedContent=" + message.getEncryptedContent() +
                ", chatId=" + message.getChat().getId() +
                ", isSecret=" + (message.getChat() != null ? message.getChat().getIsSecret() : false) +
                ", contentType=" + message.getContentType());
        return messageRepository.save(message);
    }

    // [ADD] Новый метод для сообщений с зашифрованными файлами
    public Message saveEncryptedFileMessage(Message message, MultipartFile encryptedFile, String fileNonce) {
        if (encryptedFile == null || encryptedFile.isEmpty()) {
            throw new RuntimeException("Uploaded encrypted file is empty");
        }
        if (encryptedFile.getOriginalFilename() == null) {
            throw new RuntimeException("Filename is null");
        }
        if (fileNonce == null) {
            throw new RuntimeException("Nonce is missing for encrypted file");
        }

        // Проверка для секретных чатов
        if (message.getChat() == null || message.getChat().getIsSecret() == null || !message.getChat().getIsSecret()) {
            throw new RuntimeException("Encrypted file messages are only allowed in secret chats");
        }
        if (message.getEncryptedContent() == null || message.getNonce() == null) {
            throw new RuntimeException("Encrypted content or nonce is missing for secret chat file message");
        }

        // Проверка наличия активного публичного ключа
        PublicKeyHistory publicKeyHistory = publicKeyHistoryRepository.findByUserIdAndValidUntilIsNull(message.getSender().getId());
        if (publicKeyHistory == null) {
            System.out.println("No active public key found for user: " + message.getSender().getId());
            throw new RuntimeException("No active public key found for user: " + message.getSender().getId());
        }

        // Загрузка файла
        String fileName = System.currentTimeMillis() + "_encrypted_" + transliterate(encryptedFile.getOriginalFilename());
        String filePath = StoragePaths.encrypted().resolve(fileName).toString();
        String fullFileUrl = "https://unlimitedpossibilities12.org/api/files/download/encrypted/" + fileName;
        System.out.println("Uploading encrypted file: original name=" + encryptedFile.getOriginalFilename() + ", contentType=" + encryptedFile.getContentType());

        try {
            File dest = new File(filePath);
            dest.getParentFile().mkdirs();
            encryptedFile.transferTo(dest);
            System.out.println("Encrypted file uploaded successfully: path=" + filePath);
        } catch (IOException e) {
            System.out.println("Failed to upload encrypted file: " + e.getMessage());
            throw new RuntimeException("Failed to upload encrypted file: " + e.getMessage());
        }

        // Установка fileUrl и других полей в сообщении
        message.setFileUrl(fullFileUrl);
        if (message.getMessageType() == null) {
            String contentType = encryptedFile.getContentType();
            if (encryptedFile.getOriginalFilename().endsWith(".webm")) {
                contentType = "audio/webm;codecs=opus";
            }
            message.setContentType(contentType);
            message.setMessageType(contentType != null && contentType.startsWith("audio/") ? "audio" : "file");
        }
        message.setContent(null);
        message.setTranslatedContent(null);
        message.setTranscribedContent(null);
        message.setTimestamp(ZonedDateTime.now());

        // Сохранение сообщения
        Message savedMessage = messageRepository.save(message);
        System.out.println("Saved message with fileUrl: " + savedMessage.getFileUrl() + ", messageId: " + savedMessage.getId());

        // Сохранение метаданных файла
        FileMetadata fileMetadata = new FileMetadata();
        fileMetadata.setFileUrl(fullFileUrl);
        fileMetadata.setNonce(fileNonce);
        fileMetadata.setMessage(savedMessage);
        fileMetadata.setPublicKeyId(publicKeyHistory.getId()); // Оставляем publicKeyId, как указано
        fileMetadataRepository.save(fileMetadata);
        System.out.println("Saved file metadata: fileUrl=" + fullFileUrl + ", messageId=" + savedMessage.getId() + ", nonce=" + fileNonce + ", publicKeyId=" + publicKeyHistory.getId());

        // Отправка обновлённого сообщения через WebSocket
        //webSocketService.sendMessageUpdate(savedMessage.getChat().getId(), savedMessage);
        System.out.println("Sent WebSocket update for messageId: " + savedMessage.getId() + ", chatId: " + savedMessage.getChat().getId());

        return savedMessage;
    }

    /**
     * Пометить прочитанными сообщения чата, написанные не этим человеком.
     *
     * @return только те сообщения, статус которых изменился — их и рассылаем
     */
    public List<Message> markChatRead(Long chatId, Long readerId) {
        List<Message> changed = new java.util.ArrayList<>();
        for (Message message : messageRepository.findByChatId(chatId)) {
            if (message.getSender() == null || message.getSender().getId().equals(readerId)) continue;
            if (Boolean.TRUE.equals(message.getRead_status())) continue;
            message.setRead_status(true);
            changed.add(messageRepository.save(message));
        }
        if (!changed.isEmpty()) {
            System.out.println("Marked as read on opening chat " + chatId + ": " + changed.size() + " message(s)");
        }
        return changed;
    }

    public Message markAsRead(Long messageId) {
        Message message = messageRepository.findById(messageId)
                .orElseThrow(() -> new RuntimeException("Message not found"));
        message.setRead_status(true); // Устанавливаем статус прочтения
        return messageRepository.save(message);
    }

    /** Видео ли это: по типу содержимого, а если его нет — по имени файла. */
    public static boolean видеоли(String contentType, String имяФайла) {
        if (contentType != null && contentType.toLowerCase().startsWith("video/")) {
            return true;
        }
        if (имяФайла == null) return false;
        String имя = имяФайла.toLowerCase();
        return имя.endsWith(".mp4") || имя.endsWith(".mov") || имя.endsWith(".m4v");
    }

    /**
     * Потолок для видео — 25 МБ.
     *
     * Общий предел в 100 МБ оставлен для обычных вложений: их присылают
     * изредка и с умыслом. Видео же пишется в один тык, и место на томе
     * кончится незаметно — свободных там гигабайты, а не сотни.
     */
    private static final long ПРЕДЕЛ_ВИДЕО = 25L * 1024 * 1024;

    public String uploadFile(MultipartFile file) {
        if (file.isEmpty()) {
            throw new RuntimeException("Uploaded file is empty");
        }
        if (file.getOriginalFilename() == null) {
            throw new RuntimeException("Filename is null");
        }

        if (видеоли(file.getContentType(), file.getOriginalFilename())
                && file.getSize() > ПРЕДЕЛ_ВИДЕО) {
            System.out.println("Video exceeds 25 MB: size=" + file.getSize());
            throw new RuntimeException("Video size exceeds 25 MB");
        }

        // Проверка размера файла (100 МБ = 100 * 1024 * 1024 байт)
        long maxFileSize = 100 * 1024 * 1024;
        if (file.getSize() > maxFileSize) {
            System.out.println("File size exceeds 100 MB: size=" + file.getSize());
            throw new RuntimeException("File size exceeds 100 MB");
        }

        String uploadDir = StoragePaths.uploads().toString();
        File directory = new File(uploadDir);
        if (!directory.exists()) {
            directory.mkdirs();
        }

        String originalFilename = file.getOriginalFilename();
        String contentType = file.getContentType();
        System.out.println("Uploading file: original name=" + originalFilename + ", contentType=" + contentType);

        // Преобразуем имя файла на латиницу
        String transliteratedFilename = transliterate(originalFilename);
        // Заменяем небезопасные символы
        String safeFilename = transliteratedFilename.replaceAll("[^\\w.-]", "_");
        String filename = System.currentTimeMillis() + "_" + safeFilename;
        Path filePath = Paths.get(uploadDir, filename);

        try {
            System.out.println("Uploading file: name=" + originalFilename + ", size=" + file.getSize() + ", type=" + contentType);
            Files.copy(file.getInputStream(), filePath);
            System.out.println("File uploaded successfully: path=" + filePath);
        } catch (IOException e) {
            System.out.println("Error while uploading file: " + e.getMessage());
            throw new RuntimeException("Failed to upload file: " + e.getMessage(), e);
        }

        String serverUrl = "https://unlimitedpossibilities12.org";
        return serverUrl + "/api/files/download/" + filename;
    }

    // [ADD] Новый метод для загрузки зашифрованных файлов
    /*public String uploadEncryptedFile(MultipartFile encryptedFile, String fileNonce, Message message) { // [CHANGE] Убрали filePublicKeyId
        if (encryptedFile.isEmpty()) {
            throw new RuntimeException("Uploaded encrypted file is empty");
        }
        if (encryptedFile.getOriginalFilename() == null) {
            throw new RuntimeException("Filename is null");
        }
        if (fileNonce == null) {
            throw new RuntimeException("Nonce is missing for encrypted file");
        }

        // [CHANGE] Проверяем наличие активного публичного ключа
        PublicKeyHistory publicKeyHistory = publicKeyHistoryRepository.findByUserIdAndValidUntilIsNull(message.getSender().getId());
        if (publicKeyHistory == null) {
            throw new RuntimeException("No active public key found for user: " + message.getSender().getId());
        }

        long maxFileSize = 100 * 1024 * 1024;
        if (encryptedFile.getSize() > maxFileSize) {
            System.out.println("Encrypted file size exceeds 100 MB: size=" + encryptedFile.getSize());
            throw new RuntimeException("Encrypted file size exceeds 100 MB");
        }

        String uploadDir = StoragePaths.encrypted().toString();
        File directory = new File(uploadDir);
        if (!directory.exists()) {
            directory.mkdirs();
        }

        String originalFilename = encryptedFile.getOriginalFilename();
        String contentType = encryptedFile.getContentType();
        System.out.println("Uploading encrypted file: original name=" + originalFilename + ", contentType=" + contentType);

        String transliteratedFilename = transliterate(originalFilename);
        String safeFilename = transliteratedFilename.replaceAll("[^\\w.-]", "_");
        String filename = System.currentTimeMillis() + "_encrypted_" + safeFilename;
        Path filePath = Paths.get(uploadDir, filename);

        try {
            System.out.println("Uploading encrypted file: name=" + originalFilename + ", size=" + encryptedFile.getSize() + ", type=" + contentType);
            Files.copy(encryptedFile.getInputStream(), filePath);
            System.out.println("Encrypted file uploaded successfully: path=" + filePath);
        } catch (IOException e) {
            System.out.println("Error while uploading encrypted file: " + e.getMessage());
            throw new RuntimeException("Failed to upload encrypted file: " + e.getMessage(), e);
        }

        String serverUrl = "https://unlimitedpossibilities12.org";
        String fileUrl = serverUrl + "/api/files/download/encrypted/" + filename;

        // [CHANGE] Сохраняем метаданные без publicKeyId
        FileMetadata fileMetadata = new FileMetadata();
        fileMetadata.setFileUrl(fileUrl);
        fileMetadata.setNonce(fileNonce);
        fileMetadata.setMessage(message);
        fileMetadataRepository.save(fileMetadata);
        System.out.println("Saved file metadata: fileUrl=" + fileUrl + ", nonce=" + fileNonce);

        return fileUrl;
    }*/

    private String transliterate(String input) {
        String[][] mapping = {
                {"а", "a"}, {"б", "b"}, {"в", "v"}, {"г", "g"}, {"ґ", "g"}, {"д", "d"},
                {"е", "e"}, {"є", "ye"}, {"ж", "zh"}, {"з", "z"}, {"и", "y"}, {"і", "i"},
                {"ї", "yi"}, {"й", "y"}, {"к", "k"}, {"л", "l"}, {"м", "m"}, {"н", "n"},
                {"о", "o"}, {"п", "p"}, {"р", "r"}, {"с", "s"}, {"т", "t"}, {"у", "u"},
                {"ф", "f"}, {"х", "kh"}, {"ц", "ts"}, {"ч", "ch"}, {"ш", "sh"}, {"щ", "shch"},
                {"ь", ""}, {"ю", "yu"}, {"я", "ya"},
                {"А", "A"}, {"Б", "B"}, {"В", "V"}, {"Г", "G"}, {"Ґ", "G"}, {"Д", "D"},
                {"Е", "E"}, {"Є", "Ye"}, {"Ж", "Zh"}, {"З", "Z"}, {"И", "Y"}, {"І", "I"},
                {"Ї", "Yi"}, {"Й", "Y"}, {"К", "K"}, {"Л", "L"}, {"М", "M"}, {"Н", "N"},
                {"О", "O"}, {"П", "P"}, {"Р", "R"}, {"С", "S"}, {"Т", "T"}, {"У", "U"},
                {"Ф", "F"}, {"Х", "Kh"}, {"Ц", "Ts"}, {"Ч", "Ch"}, {"Ш", "Sh"}, {"Щ", "Shch"},
                {"Ь", ""}, {"Ю", "Yu"}, {"Я", "Ya"}
        };

        for (String[] pair : mapping) {
            input = input.replace(pair[0], pair[1]);
        }
        return input;
    }

    public Message getMessageById(Long id) {
        return messageRepository.findById(id).orElse(null);
    }

    public List<Message> findByChatId(Long chatId) {
        return messageRepository.findByChatId(chatId);
    }

    public Message findByFileUrl(String fileUrl) {
        return messageRepository.findByFileUrl(fileUrl);
    }

    // [ADD] Метод для получения метаданных файла
    public FileMetadata getFileMetadataByMessageId(Long messageId) {
        return fileMetadataRepository.findByMessageId(messageId);
    }
}
