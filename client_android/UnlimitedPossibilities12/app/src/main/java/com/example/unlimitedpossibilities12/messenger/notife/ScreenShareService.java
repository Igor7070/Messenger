package com.example.unlimitedpossibilities12.messenger.notife;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.example.unlimitedpossibilities12.R;

/**
 * Служба на время показа экрана.
 *
 * Android с четырнадцатой версии не даёт снимать экран, пока не работает
 * служба переднего плана именно с видом «mediaProjection»: показать её
 * человеку обязательно, чтобы снимать экран было нельзя втихомолку.
 * Служба ничего не делает — только держит это разрешение и строку в
 * шторке, пока показ идёт.
 */
public class ScreenShareService extends Service {

    private static final String КАНАЛ = "up12_screen_share";
    private static final int НОМЕР = 7321;

    /** Включить службу перед началом показа. */
    public static void начать(Context где) {
        Intent наказ = new Intent(где, ScreenShareService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            где.startForegroundService(наказ);
        } else {
            где.startService(наказ);
        }
    }

    /** Выключить, когда показ прекращён. */
    public static void закончить(Context где) {
        где.stopService(new Intent(где, ScreenShareService.class));
    }

    @Override
    public int onStartCommand(Intent наказ, int флаги, int номер) {
        startForeground(НОМЕР, строкаВШторке());
        return START_NOT_STICKY;
    }

    private Notification строкаВШторке() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager управляющий = getSystemService(NotificationManager.class);
            if (управляющий != null && управляющий.getNotificationChannel(КАНАЛ) == null) {
                NotificationChannel канал = new NotificationChannel(
                        КАНАЛ, "Screen sharing", NotificationManager.IMPORTANCE_LOW);
                канал.setDescription("Shown while your screen is shared in a call");
                управляющий.createNotificationChannel(канал);
            }
        }
        return new NotificationCompat.Builder(this, КАНАЛ)
                .setSmallIcon(R.drawable.ic_video_call)
                .setContentTitle("Sharing your screen")
                .setContentText("The other side sees your screen while the call lasts")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    @Override
    public IBinder onBind(Intent наказ) {
        return null;
    }
}
