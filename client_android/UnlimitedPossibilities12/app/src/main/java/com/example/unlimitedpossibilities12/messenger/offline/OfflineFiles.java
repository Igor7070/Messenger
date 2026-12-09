package com.example.unlimitedpossibilities12.messenger.offline;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Присланное и отправленное — к себе в карман.
 *
 * Nearby отдаёт принятый файл ссылкой на хранилище сервисов Google, а
 * выбранный в галерее снимок — ссылкой с разрешением на один сеанс. И то
 * и другое живёт до перезапуска: после него переписка показывала на месте
 * фотографии пустой прямоугольник. Поэтому каждый файл переписки сразу
 * переписываем в собственную папку приложения и храним ссылку уже на неё.
 */
public final class OfflineFiles {

    private static final String TAG = "OfflineFiles";
    private static final String ПАПКА = "offline_files";

    private OfflineFiles() {
    }

    /**
     * @return ссылка на свою копию; если переписать не вышло — исходная
     *         ссылка, чтобы хотя бы в этот раз снимок показался
     */
    public static Uri keep(Context контекст, Uri чужая, String имя) {
        if (контекст == null || чужая == null) return чужая;
        if ("file".equals(чужая.getScheme())) return чужая;           // уже свой файл
        try {
            File папка = new File(контекст.getFilesDir(), ПАПКА);
            if (!папка.exists() && !папка.mkdirs()) return чужая;
            File свой = new File(папка, System.currentTimeMillis() + "_" + безопасное(имя));
            try (InputStream откуда = контекст.getContentResolver().openInputStream(чужая);
                 OutputStream куда = new FileOutputStream(свой)) {
                if (откуда == null) return чужая;
                byte[] буфер = new byte[64 * 1024];
                int сколько;
                while ((сколько = откуда.read(буфер)) > 0) куда.write(буфер, 0, сколько);
            }
            return FileProvider.getUriForFile(контекст,
                    контекст.getPackageName() + ".fileprovider", свой);
        } catch (Exception беда) {
            Log.e(TAG, "Не вышло забрать файл себе: " + беда.getMessage());
            return чужая;
        }
    }

    private static String безопасное(String имя) {
        if (имя == null || имя.isEmpty()) return "file";
        String чистое = имя.replaceAll("[^A-Za-z0-9._-]", "_");
        return чистое.length() > 60 ? чистое.substring(чистое.length() - 60) : чистое;
    }
}
