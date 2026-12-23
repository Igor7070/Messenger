package com.example.unlimitedpossibilities12.messenger.video;

import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import com.example.unlimitedpossibilities12.R;

/**
 * Просмотр ролика во весь экран.
 *
 * В ленте показываем только заставку: проигрыватель в каждой строке списка —
 * это десяток кодировщиков разом и подогретый телефон. Нажали — открывается
 * здесь.
 *
 * Играет ExoPlayer, а не встроенный MediaPlayer. Тот по сети читал у mp4
 * только первый кусок, если файл записан фрагментами, — а браузер пишет
 * именно такие, — и ролик из веба замирал через треть секунды, показывая в
 * полосе 0:00. ExoPlayer дочитывает остальные куски сам.
 */
@UnstableApi
public class VideoPlayerActivity extends AppCompatActivity {

    public static final String АДРЕС = "url";

    private ExoPlayer проигрыватель;

    @Override
    protected void onCreate(@Nullable Bundle сохранённое) {
        super.onCreate(сохранённое);
        setContentView(R.layout.activity_video_player);

        String адрес = getIntent().getStringExtra(АДРЕС);
        if (адрес == null || адрес.isEmpty()) {
            Toast.makeText(this, "No video", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        PlayerView окно = findViewById(R.id.player_video);
        /*
           Шаг перемотки — пять секунд в обе стороны.

           По умолчанию проигрыватель отступает на пять назад, а прыгает на
           пятнадцать вперёд: это мерки для кино. В переписке ролик с камеры
           не длиннее минуты, и прыжок на пятнадцать секунд означал просто
           «в конец», а кнопки с разными числами сбивали с толку.
         */
        проигрыватель = new ExoPlayer.Builder(this)
                .setSeekBackIncrementMs(5000)
                .setSeekForwardIncrementMs(5000)
                .build();
        окно.setPlayer(проигрыватель);

        проигрыватель.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException беда) {
                Toast.makeText(VideoPlayerActivity.this, "Could not play the video", Toast.LENGTH_LONG).show();
                finish();
            }
        });

        проигрыватель.setMediaItem(MediaItem.fromUri(Uri.parse(адрес)));
        проигрыватель.prepare();
        проигрыватель.setPlayWhenReady(true);

        findViewById(R.id.player_close).setOnClickListener(в -> finish());
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Уходя с экрана, звук за собой не оставляем.
        if (проигрыватель != null) проигрыватель.pause();
    }

    @Override
    protected void onDestroy() {
        if (проигрыватель != null) {
            проигрыватель.release();
            проигрыватель = null;
        }
        super.onDestroy();
    }
}
