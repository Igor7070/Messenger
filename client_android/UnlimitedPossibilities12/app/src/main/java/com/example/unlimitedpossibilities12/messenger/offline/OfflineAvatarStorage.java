package com.example.unlimitedpossibilities12.messenger.offline;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class OfflineAvatarStorage {

    private static final String TAG = "AvatarStorage";
    private static final String PREF_NAME = "offline_avatars";

    private final Context context;
    private final SharedPreferences prefs;

    public OfflineAvatarStorage(Context context) {
        this.context = context;
        this.prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        забытьЧужие();
    }

    /**
     * Выбросить записи, которые всё равно не открыть.
     *
     * Полученный аватар прежде запоминался тем самым адресом, по которому его
     * положил Nearby (`content://…gms.fileprovider/…`). Эти файлы — не наши:
     * служба их убирает, а право читать их живёт недолго. От каждой встречи
     * оставалась запись-пустышка, и к этому дню их накопились десятки. Свои,
     * переложенные к себе, начинаются с file:// или с нашего fileprovider.
     */
    private void забытьЧужие() {
        try {
            java.util.List<String> вон = new java.util.ArrayList<>();
            for (java.util.Map.Entry<String, ?> запись : prefs.getAll().entrySet()) {
                Object значение = запись.getValue();
                if (!(значение instanceof String)) continue;
                String адрес = (String) значение;
                if (адрес.startsWith("content://com.google.android.gms")) вон.add(запись.getKey());
            }
            if (вон.isEmpty()) return;
            SharedPreferences.Editor правка = prefs.edit();
            for (String ключ : вон) правка.remove(ключ);
            правка.apply();
            Log.d(TAG, "Выброшено записей с чужими адресами: " + вон.size());
        } catch (Exception e) {
            Log.e(TAG, "Не вышло прибрать старые аватары", e);
        }
    }

    /**
     * Запомнить пришедший аватар.
     *
     * Кладём его к себе (иначе файл уйдёт вместе с временной папкой Nearby) и
     * записываем сразу под двумя ключами: по номеру соединения — на эту
     * встречу, по ключу устройства — навсегда. Номер Nearby выдаёт заново при
     * каждой встрече, и без второго ключа аватар терялся на следующий же раз.
     */
    public Uri принять(String endpointId, String peerId, String имя, Uri пришедший) {
        if (пришедший == null) return null;
        Uri свой = OfflineFiles.keep(context, пришедший, "avatar.jpg");
        if (endpointId != null) saveAvatar(endpointId, свой);
        if (peerId != null) saveAvatar(peerId, свой);
        if (имя != null && !имя.trim().isEmpty()) saveAvatar(поИмени(имя), свой);
        return свой;
    }

    /**
     * Аватар человека: по ключу устройства, по номеру соединения, по имени.
     *
     * Ключ устройства самый надёжный, но в первые секунды встречи он ещё не
     * известен — его присылают отдельной меткой уже после соединения. Номер
     * соединения Nearby выдаёт заново каждый раз. Поэтому третьей попыткой
     * идёт имя: оно у соседа на виду с самого начала. Имя могут сменить —
     * тогда снимок придёт заново при следующей встрече.
     */
    public Uri найти(String endpointId, String peerId, String имя) {
        Uri поКлючу = peerId == null ? null : getAvatar(peerId);
        if (поКлючу != null) return поКлючу;
        Uri поНомеру = endpointId == null ? null : getAvatar(endpointId);
        if (поНомеру != null) return поНомеру;
        return имя == null || имя.trim().isEmpty() ? null : getAvatar(поИмени(имя));
    }

    private static String поИмени(String имя) {
        return "имя:" + имя.trim();
    }

    /**
     * Сохраняет аватар из URI (для полученных аватаров)
     */
    public void saveAvatar(String endpointId, Uri avatarUri) {
        if (avatarUri != null) {
            prefs.edit().putString(endpointId, avatarUri.toString()).apply();
            Log.d(TAG, "Аватар сохранён по URI для " + endpointId);
        }
    }

    /**
     * Подготавливает аватар для отправки (копирует в кэш и возвращает file:// URI)
     * Используется при отправке своего аватара
     */
    public Uri prepareAvatarForSending(Uri originalUri) {
        if (originalUri == null) return null;

        try {
            File cacheFile = new File(context.getCacheDir(), "my_avatar_send.jpg");

            try (InputStream is = context.getContentResolver().openInputStream(originalUri);
                 FileOutputStream fos = new FileOutputStream(cacheFile)) {

                byte[] buffer = new byte[4096];
                int len;
                while ((len = is.read(buffer)) > 0) {
                    fos.write(buffer, 0, len);
                }
            }

            Log.d(TAG, "Аватар подготовлен для отправки: " + cacheFile.length() + " байт");
            return Uri.fromFile(cacheFile);

        } catch (Exception e) {
            Log.e(TAG, "Ошибка подготовки аватара для отправки", e);
            return null;
        }
    }

    /**
     * Получить URI аватара
     */
    public Uri getAvatar(String endpointId) {
        String uriStr = prefs.getString(endpointId, null);
        if (uriStr != null) {
            Uri uri = Uri.parse(uriStr);
            if ("file".equals(uri.getScheme())) {
                File file = new File(uri.getPath());
                if (!file.exists()) {
                    Log.w(TAG, "Файл аватара не найден: " + uri.getPath());
                    return null;
                }
            }
            return uri;
        }
        return null;
    }

    /**
     * Удалить аватар
     */
    public void removeAvatar(String endpointId) {
        Uri uri = getAvatar(endpointId);
        if (uri != null && "file".equals(uri.getScheme())) {
            File file = new File(uri.getPath());
            if (file.exists()) {
                file.delete();
            }
        }

        prefs.edit().remove(endpointId).apply();
        Log.d(TAG, "Аватар удалён для " + endpointId);
    }

    /**
     * Очистить всё
     */
    public void clearAll() {
        prefs.edit().clear().apply();
    }
}
