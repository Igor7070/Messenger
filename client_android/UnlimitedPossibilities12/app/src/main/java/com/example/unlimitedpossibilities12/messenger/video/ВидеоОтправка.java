package com.example.unlimitedpossibilities12.messenger.video;

import android.content.Context;
import android.util.Log;
import android.widget.Toast;

import com.example.unlimitedpossibilities12.api.ApiService;
import com.example.unlimitedpossibilities12.api.FileUploadResponse;

import java.io.File;
import java.nio.file.Files;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Отправка снятого ролика: сперва сам файл, потом его обложка.
 *
 * Вынесено из экранов переписки: личная и групповая делали бы одно и то
 * же, а разошлись бы со временем в мелочах.
 *
 * Обложка уходит отдельным файлом, а не внутри ролика: лента показывает
 * её сразу, не трогая само видео, — на телефоне это чужой трафик и
 * пустое ожидание.
 */
public final class ВидеоОтправка {

    private static final String TAG = "ВидеоОтправка";

    /** Что делать, когда оба файла на сервере. */
    public interface Готово {
        void готово(String адресРолика, String адресОбложки);
    }

    private ВидеоОтправка() {
    }

    public static void отправить(Context где, ApiService сеть, File ролик, File обложка, Готово дальше) {
        if (ролик == null || !ролик.exists()) {
            Toast.makeText(где, "No recording to send", Toast.LENGTH_SHORT).show();
            return;
        }

        Toast.makeText(где, "Sending the recording…", Toast.LENGTH_SHORT).show();
        залить(где, сеть, ролик, "video/mp4", адресРолика -> {
            if (адресРолика == null) {
                Toast.makeText(где, "Could not upload the recording", Toast.LENGTH_LONG).show();
                return;
            }
            if (обложка == null || !обложка.exists()) {
                дальше.готово(адресРолика, null);
                прибрать(ролик, обложка);
                return;
            }
            // Обложка не вышла — не беда: проигрыватель обойдётся без заставки,
            // ради неё одной сообщение терять незачем.
            залить(где, сеть, обложка, "image/jpeg", адресОбложки -> {
                дальше.готово(адресРолика, адресОбложки);
                прибрать(ролик, обложка);
            });
        });
    }

    private interface Один {
        void готов(String адрес);
    }

    private static void залить(Context где, ApiService сеть, File файл, String тип, Один дальше) {
        try {
            byte[] байты = Files.readAllBytes(файл.toPath());
            RequestBody тело = RequestBody.create(MediaType.parse(тип), байты);
            MultipartBody.Part кусок = MultipartBody.Part.createFormData("file", файл.getName(), тело);
            сеть.uploadFile(кусок).enqueue(new Callback<FileUploadResponse>() {
                @Override
                public void onResponse(Call<FileUploadResponse> звонок, Response<FileUploadResponse> ответ) {
                    if (ответ.isSuccessful() && ответ.body() != null) {
                        дальше.готов(ответ.body().getFileUrl());
                    } else {
                        Log.e(TAG, "Не залился " + файл.getName() + ": код " + ответ.code());
                        дальше.готов(null);
                    }
                }

                @Override
                public void onFailure(Call<FileUploadResponse> звонок, Throwable беда) {
                    Log.e(TAG, "Не залился " + файл.getName() + ": " + беда.getMessage());
                    дальше.готов(null);
                }
            });
        } catch (Exception е) {
            Log.e(TAG, "Файл не прочитался: " + е.getMessage());
            дальше.готов(null);
        }
    }

    private static void прибрать(File... файлы) {
        for (File ф : файлы) {
            if (ф != null && ф.exists()) ф.delete();
        }
    }
}
