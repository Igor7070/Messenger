package com.example.unlimitedpossibilities12.messenger.video;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import androidx.core.app.NotificationCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.example.unlimitedpossibilities12.R;

import java.io.File;

/**
 * Запись экрана в файл.
 *
 * Живёт службой, а не в окне, по двум причинам. Первая: Android с
 * четырнадцатой версии не даёт снимать экран, пока не работает служба
 * переднего плана именно с видом «mediaProjection» — чтобы снимать было
 * нельзя втихомолку. Вторая важнее: записывать экран имеет смысл, когда
 * человек ушёл из мессенджера и показывает что-то другое, а окно к тому
 * времени может быть уже уничтожено системой. Служба переживает это.
 *
 * Остановить можно из шторки — там висит кнопка, иначе человеку пришлось
 * бы возвращаться в приложение, и запись кончалась бы кадром переписки.
 */
public class ScreenRecordService extends Service {

    private static final String TAG = "ScreenRecordService";
    private static final String КАНАЛ = "up12_screen_record";
    private static final int НОМЕР = 7322;

    public static final String НАЧАТЬ = "up12.record.start";
    public static final String ОСТАНОВИТЬ = "up12.record.stop";
    public static final String ГОТОВО = "up12.record.done";
    public static final String ФАЙЛ = "file";
    public static final String БЕДА = "error";

    /** Три минуты: дальше ролик становится тяжелее места на сервере. */
    public static final int ПРЕДЕЛ_СЕКУНД = 180;

    /** Идёт ли запись прямо сейчас — чтобы окно знало, что показывать. */
    public static volatile boolean пишем = false;

    private MediaProjection проекция;
    private MediaRecorder писарь;
    private VirtualDisplay экран;
    private File файл;
    private final Handler часы = new Handler(Looper.getMainLooper());
    private Runnable будильник;

    @Override
    public int onStartCommand(Intent наказ, int флаги, int номер) {
        String что = наказ == null ? null : наказ.getAction();

        if (ОСТАНОВИТЬ.equals(что)) {
            завершить(null);
            return START_NOT_STICKY;
        }

        // Передний план поднимаем до того, как спросим проекцию: иначе
        // система отвечает «media projections require a foreground service
        // of type mediaProjection» и ничего не снимает.
        поднятьПередний();

        if (НАЧАТЬ.equals(что)) {
            int ответ = наказ.getIntExtra("resultCode", 0);
            Intent согласие = наказ.getParcelableExtra("data");
            начать(ответ, согласие);
        }
        return START_NOT_STICKY;
    }

    private void начать(int ответ, Intent согласие) {
        try {
            MediaProjectionManager управляющий =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            проекция = управляющий.getMediaProjection(ответ, согласие);
            if (проекция == null) {
                сообщить(null, "Screen recording was not allowed");
                stopSelf();
                return;
            }

            проекция.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    // Человек прекратил показ системной кнопкой.
                    завершить(null);
                }
            }, часы);

            DisplayMetrics мера = new DisplayMetrics();
            WindowManager окна = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            окна.getDefaultDisplay().getRealMetrics(мера);

            // Пишем не в полный размер экрана: 1080×2340 за три минуты дают
            // десятки мегабайт, а разобрать на такой записи всё равно нечего
            // сверх того, что видно в половинном.
            int ширина = чётно(мера.widthPixels / 2);
            int высота = чётно(мера.heightPixels / 2);

            файл = new File(getCacheDir(), "screen_" + System.currentTimeMillis() + ".mp4");

            писарь = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? new MediaRecorder(this) : new MediaRecorder();
            писарь.setAudioSource(MediaRecorder.AudioSource.MIC);
            писарь.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            писарь.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            писарь.setOutputFile(файл.getAbsolutePath());
            писарь.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            писарь.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            писарь.setVideoSize(ширина, высота);
            писарь.setVideoFrameRate(15); // экран — не кино, движения мало
            писарь.setVideoEncodingBitRate(1_500_000);
            писарь.setAudioEncodingBitRate(96_000);
            писарь.setAudioSamplingRate(44_100);
            писарь.setMaxDuration(ПРЕДЕЛ_СЕКУНД * 1000);
            писарь.setOnInfoListener((кто, что, ещё) -> {
                if (что == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                    завершить(null);
                }
            });
            писарь.prepare();

            экран = проекция.createVirtualDisplay("UP12ScreenRecord",
                    ширина, высота, мера.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    писарь.getSurface(), null, часы);

            писарь.start();
            пишем = true;
            обновитьШторку();
            Log.d(TAG, "Запись экрана пошла: " + ширина + "x" + высота);

            // Запас на случай, если система не пришлёт своё извещение о
            // пределе: без него запись шла бы до скончания места.
            будильник = () -> завершить(null);
            часы.postDelayed(будильник, (ПРЕДЕЛ_СЕКУНД + 2) * 1000L);

        } catch (Exception е) {
            Log.e(TAG, "Не вышло начать запись экрана", е);
            сообщить(null, "Could not start screen recording");
            прибрать();
            stopSelf();
        }
    }

    private void завершить(String беда) {
        if (!пишем) {
            прибрать();
            stopSelf();
            return;
        }
        пишем = false;
        if (будильник != null) часы.removeCallbacks(будильник);

        File вышло = файл;
        try {
            писарь.stop();
        } catch (Exception е) {
            // Остановка в первые полсекунды — обычное дело: кодировщик не
            // успел выдать ни одного кадра, и файл выходит пустым.
            Log.e(TAG, "Остановка записи с ошибкой: " + е.getMessage());
            вышло = null;
            беда = "The recording was too short";
        }
        прибрать();
        сообщить(вышло, беда);
        stopSelf();
    }

    private void прибрать() {
        try {
            if (писарь != null) писарь.release();
        } catch (Exception ignored) {
        }
        писарь = null;
        try {
            if (экран != null) экран.release();
        } catch (Exception ignored) {
        }
        экран = null;
        try {
            if (проекция != null) проекция.stop();
        } catch (Exception ignored) {
        }
        проекция = null;
        stopForeground(true);
    }

    private void сообщить(File готовый, String беда) {
        Intent весть = new Intent(ГОТОВО);
        if (готовый != null && готовый.exists() && готовый.length() > 0) {
            весть.putExtra(ФАЙЛ, готовый.getAbsolutePath());
        } else if (беда == null) {
            беда = "The recording came out empty";
        }
        if (беда != null) весть.putExtra(БЕДА, беда);
        LocalBroadcastManager.getInstance(this).sendBroadcast(весть);
    }

    private static int чётно(int число) {
        return число % 2 == 0 ? число : число - 1; // кодировщик не любит нечётных сторон
    }

    private void поднятьПередний() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(НОМЕР, шторка(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(НОМЕР, шторка());
        }
    }

    private void обновитьШторку() {
        NotificationManager управляющий = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (управляющий != null) управляющий.notify(НОМЕР, шторка());
    }

    private Notification шторка() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager управляющий = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (управляющий != null && управляющий.getNotificationChannel(КАНАЛ) == null) {
                NotificationChannel канал = new NotificationChannel(КАНАЛ,
                        "Screen recording", NotificationManager.IMPORTANCE_LOW);
                канал.setShowBadge(false);
                управляющий.createNotificationChannel(канал);
            }
        }

        /*
          «Стоп» ведёт в окно записи, а не прямо в службу. Служба остановилась
          бы и так, но шторка осталась бы висеть поверх приложения, и человек
          смотрел бы на свои уведомления вместо того, что он снял. Переход в
          окно андроид закрывает шторку сам.
         */
        Intent стоп = new Intent(this, VideoRecordActivity.class)
                .setAction(ОСТАНОВИТЬ)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        int флаги = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent ожидание = PendingIntent.getActivity(this, 1, стоп, флаги);

        return new NotificationCompat.Builder(this, КАНАЛ)
                .setSmallIcon(R.drawable.ic_video_call)
                .setContentTitle(пишем ? "Recording the screen" : "Getting ready to record")
                .setContentText(пишем ? "Tap Stop when you are done" : null)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, "Stop", ожидание)
                .build();
    }

    /** Начать запись: согласие уже получено окном. */
    public static void начать(Context где, int ответ, Intent согласие) {
        Intent наказ = new Intent(где, ScreenRecordService.class)
                .setAction(НАЧАТЬ)
                .putExtra("resultCode", ответ)
                .putExtra("data", согласие);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            где.startForegroundService(наказ);
        } else {
            где.startService(наказ);
        }
    }

    /** Остановить запись из приложения. */
    public static void остановить(Context где) {
        где.startService(new Intent(где, ScreenRecordService.class).setAction(ОСТАНОВИТЬ));
    }

    @Override
    public void onDestroy() {
        пишем = false;
        прибрать();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent наказ) {
        return null;
    }
}
