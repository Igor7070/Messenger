package com.example.unlimitedpossibilities12.messenger;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Карточка вложения — одна на все переписки: обычную, секретную,
 * групповую. Прежде на месте файла стояла светло-голубая плашка
 * «📄 Download file»: ни имени, ни веса, и сама она выбивалась из
 * тёмного вида приложения.
 */
public final class FileCard {

    private static final String TAG = "FileCard";
    private static final ExecutorService ГОНЦЫ = Executors.newFixedThreadPool(2);
    private static final Handler ДОМОЙ = new Handler(Looper.getMainLooper());
    private static final Map<String, Long> ВЕСА = Collections.synchronizedMap(new HashMap<>());

    private FileCard() {
    }

    /** Показать карточку: имя из ссылки, вес — запросом к серверу. */
    public static void показать(View карточка, TextView имя, TextView вес, String ссылка) {
        if (карточка != null) карточка.setVisibility(View.VISIBLE);
        if (имя == null || вес == null) return;

        String имяФайла = имяИзСсылки(ссылка);
        имя.setText(имяФайла);
        вес.setText(вид(имяФайла));
        вес.setTag(ссылка);

        Long известный = ВЕСА.get(ссылка);
        if (известный != null) {
            вес.setText(весИВид(известный, имяФайла));
            return;
        }
        ГОНЦЫ.execute(() -> {
            long сколько = спроситьВес(ссылка);
            if (сколько < 0) return;
            ВЕСА.put(ссылка, сколько);
            ДОМОЙ.post(() -> {
                if (ссылка.equals(вес.getTag())) вес.setText(весИВид(сколько, имяФайла));
            });
        });
    }

    /** То же, но для файла, что уже лежит у нас: вес знаем и так. */
    public static void показать(View карточка, TextView имя, TextView вес, String имяФайла, long байт) {
        if (карточка != null) карточка.setVisibility(View.VISIBLE);
        if (имя == null || вес == null) return;
        имя.setText(имяФайла);
        вес.setTag(null);
        вес.setText(байт > 0 ? весИВид(байт, имяФайла) : вид(имяФайла));
    }

    /**
     * Имя для показа. На сервере файл лежит с меткой времени впереди —
     * «1796835108748_отчёт.pdf»; человеку нужна только вторая половина.
     */
    public static String имяИзСсылки(String ссылка) {
        if (ссылка == null || ссылка.isEmpty()) return "File";
        String хвост = ссылка;
        int черта = хвост.lastIndexOf('/');
        if (черта >= 0 && черта < хвост.length() - 1) хвост = хвост.substring(черта + 1);
        try {
            хвост = URLDecoder.decode(хвост, "UTF-8");
        } catch (Exception ignored) {
        }
        int подчёрк = хвост.indexOf('_');
        if (подчёрк > 0 && хвост.substring(0, подчёрк).matches("[0-9]{6,}")) {
            хвост = хвост.substring(подчёрк + 1);
        }
        return хвост.isEmpty() ? "File" : хвост;
    }

    /** «1.3 MB · PDF» — вес и чем открывать. */
    private static String весИВид(long байт, String имя) {
        String в = вид(имя);
        return человечно(байт) + (в.isEmpty() ? "" : " · " + в);
    }

    private static String вид(String имя) {
        int точка = имя == null ? -1 : имя.lastIndexOf('.');
        if (точка > 0 && точка < имя.length() - 1 && имя.length() - точка <= 6) {
            return имя.substring(точка + 1).toUpperCase(Locale.US);
        }
        return "";
    }

    private static String человечно(long байт) {
        if (байт < 1024) return байт + " B";
        if (байт < 1024 * 1024) return String.format(Locale.US, "%.0f KB", байт / 1024f);
        return String.format(Locale.US, "%.1f MB", байт / (1024f * 1024f));
    }

    /** Спрашиваем у сервера вес: сам файл ради этого тянуть незачем. */
    private static long спроситьВес(String ссылка) {
        HttpURLConnection связь = null;
        try {
            String адрес = ссылка.replace("/api/files/download/", "/api/files/info/")
                    .replace("/uploads/", "/api/files/info/");
            if (адрес.equals(ссылка)) return -1;
            связь = (HttpURLConnection) new URL(адрес).openConnection();
            связь.setConnectTimeout(8000);
            связь.setReadTimeout(8000);
            if (связь.getResponseCode() != 200) return -1;
            StringBuilder ответ = new StringBuilder();
            try (BufferedReader чтец = new BufferedReader(new InputStreamReader(связь.getInputStream()))) {
                String строка;
                while ((строка = чтец.readLine()) != null) ответ.append(строка);
            }
            return new JSONObject(ответ.toString()).optLong("size", -1);
        } catch (Exception e) {
            Log.w(TAG, "Вес файла не узнать: " + e.getMessage());
            return -1;
        } finally {
            if (связь != null) связь.disconnect();
        }
    }
}
