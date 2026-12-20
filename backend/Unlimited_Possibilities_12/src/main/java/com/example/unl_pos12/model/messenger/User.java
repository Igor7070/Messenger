package com.example.unl_pos12.model.messenger;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;

import java.util.ArrayList;
import java.util.List;

@Entity
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Имя входа. Уникальность обязательна и держится самой базой: проверка
     * «такое имя занято» и вставка — два отдельных шага, и две регистрации,
     * пришедшие одновременно, обе её проходили. Появлялась пара учётных
     * записей с одним именем, после чего вход ломался для обеих: поиск по
     * имени возвращал два результата вместо одного.
     */
    @Column(nullable = false, unique = true)
    private String username;
    // WRITE_ONLY: пароль принимается из JSON (регистрация/логин), но никогда
    // не отдаётся наружу. Без этого он уходил в открытом виде в объекте sender
    // каждого сообщения всем участникам чата и в GET /api/users.
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String password; // Храните пароли в зашифрованном виде

    /**
     * Имя, которым человека видят: его он меняет когда захочет, и
     * совпадать с чужим ему не запрещено. Имя входа выше остаётся
     * прежним и неизменным — по нему находят, им входят, и из него же
     * сложены названия личных переписок и имена файлов с аватарами.
     * Пусто — значит показываем имя входа.
     */
    @Column(length = 64)
    private String displayName;

    //@Lob // Указываем, что это большое поле
    private String info; // Информация о пользователе
    private String avatar; // Путь к аватару или байтовый массив
    private boolean online; // "online" или "offline"
    private Long lastHeartbeat; // Временная метка последнего сердцебиения (в миллисекундах)

    @ManyToMany
    @JoinTable(
            name = "user_chats",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "chat_id")
    )
    @JsonIgnore // Исключаем privateChats из сериализации
    private List<Chat> privateChats = new ArrayList<>(); // Список приватных чатов

    /** Токен доступа к API. Не хранится в базе, заполняется только в ответе логина/регистрации. */
    @Transient
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String token;

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }

    /**
     * Отпечаток кода восстановления. Почты и телефона у учётной записи нет,
     * так что забытый пароль прежде означал потерянную запись. Код человек
     * получает один раз и хранит у себя; здесь лежит только его отпечаток,
     * так что из базы код не прочитать. Пусто — кода нет, восстановить
     * нечем, пока человек не возьмёт новый в настройках.
     */
    @JsonIgnore
    @Column(length = 100)
    private String recoveryHash;

    public String getRecoveryHash() { return recoveryHash; }
    public void setRecoveryHash(String recoveryHash) { this.recoveryHash = recoveryHash; }

    /** Сам код — только в ответе на его выдачу, в базу не попадает. */
    @Transient
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String recoveryCode;

    public String getRecoveryCode() { return recoveryCode; }
    public void setRecoveryCode(String recoveryCode) { this.recoveryCode = recoveryCode; }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    /** Как человека показывать: своё имя, а если его нет — имя входа. */
    @JsonIgnore
    public String getVisibleName() {
        return displayName == null || displayName.isBlank() ? username : displayName;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getInfo() {
        return info;
    }

    public void setInfo(String info) {
        this.info = info;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public List<Chat> getPrivateChats() {
        return privateChats;
    }

    public void setPrivateChats(List<Chat> privateChats) {
        this.privateChats = privateChats;
    }

    public boolean isOnline() { return online; }

    public void setOnline(boolean online) { this.online = online; }
    public Long getLastHeartbeat() {
        return lastHeartbeat;
    }

    public void setLastHeartbeat(Long lastHeartbeat) {
        this.lastHeartbeat = lastHeartbeat;
    }
}
