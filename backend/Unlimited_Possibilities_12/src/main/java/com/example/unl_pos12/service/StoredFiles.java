package com.example.unl_pos12.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Убрать вложение с тома.
 *
 * Прежде удаление сообщения снимало только запись в базе, а сам файл —
 * видео, голосовое, снимок, документ, обложка ролика — оставался лежать в
 * uploads навсегда. Том у Railway невелик, и брошенное копилось без счёта
 * и без вида: по нему нельзя было понять, где живое вложение, а где след
 * давно стёртого разговора.
 *
 * Здесь адрес вложения превращается обратно в путь на томе и файл
 * удаляется. Имя берём только из нашего же адреса и сверяем, что
 * получившийся путь не вышел за свою папку: «..» в имени иначе увело бы
 * удаление куда угодно.
 */
public final class StoredFiles {

    private StoredFiles() {
    }

    private static final String ОТКРЫТЫЕ = "/api/files/download/";
    private static final String ОТКРЫТЫЕ_СТАРЫЕ = "/uploads/";
    private static final String ШИФРОВАННЫЕ = "/api/files/download/encrypted/";

    /** Убрать несколько вложений разом; null и пустые адреса пропускаем. */
    public static void убрать(String... адреса) {
        if (адреса == null) return;
        for (String адрес : адреса) {
            убратьОдин(адрес);
        }
    }

    public static void убратьОдин(String адрес) {
        if (адрес == null || адрес.isBlank()) return;
        try {
            Path путь = путьПоАдресу(адрес);
            if (путь == null) return;
            if (Files.deleteIfExists(путь)) {
                System.out.println("Вложение убрано с тома: " + путь);
            }
        } catch (Exception e) {
            // Не удалось — сообщение всё равно удаляем: лишний файл на томе
            // досаднее, чем сообщение, которое не получилось стереть.
            System.err.println("Не вышло убрать вложение " + адрес + ": " + e.getMessage());
        }
    }

    /** Адрес вложения → путь на томе; чужой или непонятный адрес → null. */
    static Path путьПоАдресу(String адрес) {
        String без = адрес.split("[?#]")[0];
        Path папка;
        String имя;
        if (без.contains(ШИФРОВАННЫЕ)) {
            папка = StoragePaths.encrypted();
            имя = без.substring(без.indexOf(ШИФРОВАННЫЕ) + ШИФРОВАННЫЕ.length());
        } else if (без.contains(ОТКРЫТЫЕ)) {
            папка = StoragePaths.uploads();
            имя = без.substring(без.indexOf(ОТКРЫТЫЕ) + ОТКРЫТЫЕ.length());
        } else if (без.contains(ОТКРЫТЫЕ_СТАРЫЕ)) {
            папка = StoragePaths.uploads();
            имя = без.substring(без.indexOf(ОТКРЫТЫЕ_СТАРЫЕ) + ОТКРЫТЫЕ_СТАРЫЕ.length());
        } else {
            return null;   // blob:, data:, чужой сервер — не наше дело
        }
        имя = java.net.URLDecoder.decode(имя, StandardCharsets.UTF_8);
        if (имя.isBlank()) return null;

        Path корень = папка.toAbsolutePath().normalize();
        Path путь = корень.resolve(имя).normalize();
        if (!путь.startsWith(корень)) {
            System.err.println("Подозрительный адрес вложения, удалять не стану: " + адрес);
            return null;
        }
        return путь;
    }
}
