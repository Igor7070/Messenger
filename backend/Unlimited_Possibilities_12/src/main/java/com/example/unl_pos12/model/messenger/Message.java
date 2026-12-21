package com.example.unl_pos12.model.messenger;

import com.fasterxml.jackson.annotation.JsonBackReference;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;

import java.time.ZonedDateTime;

@Entity
public class Message {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(columnDefinition = "MEDIUMTEXT")
    private String content;
    @Column(columnDefinition = "MEDIUMTEXT")
    private String encryptedContent; // Поле для E2EE
    @Column(columnDefinition = "TEXT")
    private String nonce; // Поле для E2EE
    @Column(columnDefinition = "MEDIUMTEXT")
    private String translatedContent;
    private String translationLanguage;
    private String fileUrl; // URL файла...
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "sender_id")
    private User sender;
    /*@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
    private LocalDateTime timestamp;*/
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
    private ZonedDateTime timestamp;

    //@ManyToOne(fetch = FetchType.EAGER)
    //@JoinColumn(name = "chat_id")
    @ManyToOne
    @JoinColumn(name = "chat_id")
    @JsonBackReference
    private Chat chat;
    private Boolean delivered_status; // Статус доставки
    private Boolean read_status;      // Статус прочтения
    @Column(name = "message_type")
    private String messageType; // Поле: "text", "file", "audio"
    private String contentType; // Поле для хранения contentType
    @Column(name = "transcribed_content")
    private String transcribedContent; // Поле для транскрипции
    @Column(name = "client_message_id", nullable = true)
    private String clientMessageId;
    @Column(name = "public_key_id") // [ADD]
    private Long publicKeyId;

    /**
     * Сведения о вложении, которые прежде спрашивали отдельно.
     *
     * У зашифрованного файла свой nonce и свой ключ; они лежат в отдельной
     * записи, и клиент ходил за ними на каждое вложение — лишний круг
     * перед самой загрузкой файла. В базе их не держим, подставляем на
     * выдаче истории.
     */
    @jakarta.persistence.Transient
    private String fileNonce;

    @jakarta.persistence.Transient
    private Long filePublicKeyId;

    /** Ссылка на зашифрованный файл: у части вложений она только тут. */
    @jakarta.persistence.Transient
    private String fileMetaUrl;

    public String getFileMetaUrl() {
        return fileMetaUrl;
    }

    public void setFileMetaUrl(String fileMetaUrl) {
        this.fileMetaUrl = fileMetaUrl;
    }

    public String getFileNonce() {
        return fileNonce;
    }

    public void setFileNonce(String fileNonce) {
        this.fileNonce = fileNonce;
    }

    public Long getFilePublicKeyId() {
        return filePublicKeyId;
    }

    public void setFilePublicKeyId(Long filePublicKeyId) {
        this.filePublicKeyId = filePublicKeyId;
    }

    /**
     * Обложка видео: первый кадр, снятый при записи.
     *
     * Без неё лента и список переписок тянули бы ролик целиком ради
     * картинки-заставки — на телефоне это чужой трафик и пустое ожидание.
     */
    @Column(name = "preview_url")
    private String previewUrl;

    public String getPreviewUrl() {
        return previewUrl;
    }

    public void setPreviewUrl(String previewUrl) {
        this.previewUrl = previewUrl;
    }

    /**
     * Кому это сообщение больше не показывать: номера через запятую.
     *
     * Удаление «только у себя» не сносит запись — собеседник её видит, —
     * а помечает её скрытой для того, кто убрал.
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "hidden_for", length = 1024)
    private String hiddenFor;

    public String getHiddenFor() {
        return hiddenFor;
    }

    public void setHiddenFor(String hiddenFor) {
        this.hiddenFor = hiddenFor;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getTranslatedContent() {
        return translatedContent;
    }

    public void setTranslatedContent(String translatedContent) {
        this.translatedContent = translatedContent;
    }

    public String getTranslationLanguage() {
        return translationLanguage;
    }

    public void setTranslationLanguage(String translationLanguage) {
        this.translationLanguage = translationLanguage;
    }

    public User getSender() {
        return sender;
    }

    public void setSender(User sender) {
        this.sender = sender;
    }

    /*public LocalDateTime getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(LocalDateTime timestamp) {
        this.timestamp = timestamp;
    }*/

    public ZonedDateTime getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(ZonedDateTime timestamp) {
        this.timestamp = timestamp;
    }

    public String getFileUrl() {
        return fileUrl;
    }

    public void setFileUrl(String fileUrl) {
        this.fileUrl = fileUrl;
    }

    public Chat getChat() {
        return chat;
    }

    public void setChat(Chat chat) {
        this.chat = chat;
    }

    public Boolean getDelivered_status() {
        return delivered_status;
    }

    public void setDelivered_status(Boolean delivered_status) {
        this.delivered_status = delivered_status;
    }

    public Boolean getRead_status() {
        return read_status;
    }

    public void setRead_status(Boolean read_status) {
        this.read_status = read_status;
    }

    public String getMessageType() {
        return messageType;
    }

    public void setMessageType(String messageType) {
        this.messageType = messageType;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public String getTranscribedContent() {
        return transcribedContent;
    }

    public void setTranscribedContent(String transcribedContent) {
        this.transcribedContent = transcribedContent;
    }

    public String getEncryptedContent() {
        return encryptedContent;
    }

    public void setEncryptedContent(String encryptedContent) {
        this.encryptedContent = encryptedContent;
    }

    public String getNonce() {
        return nonce;
    }

    public void setNonce(String nonce) {
        this.nonce = nonce;
    }

    public String getClientMessageId() {
        return clientMessageId;
    }

    public void setClientMessageId(String clientMessageId) {
        this.clientMessageId = clientMessageId;
    }

    public Long getPublicKeyId() { return publicKeyId; }

    public void setPublicKeyId(Long publicKeyId) { this.publicKeyId = publicKeyId; }
}
