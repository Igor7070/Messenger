package com.example.unlimitedpossibilities12.messenger.video;

import android.net.Uri;
import android.os.Bundle;
import android.widget.MediaController;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.example.unlimitedpossibilities12.R;

/**
 * Просмотр ролика во весь экран.
 *
 * В ленте показываем только заставку: проигрыватель в каждой строке
 * списка — это десяток кодировщиков разом и подогретый телефон. Нажали —
 * открывается здесь, и сервер отдаёт ролик кусками, так что перемотка
 * работает, не выкачивая всё целиком.
 */
public class VideoPlayerActivity extends AppCompatActivity {

    public static final String АДРЕС = "url";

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

        VideoView вид = findViewById(R.id.player_video);
        MediaController управление = new MediaController(this);
        управление.setAnchorView(вид);
        вид.setMediaController(управление);
        вид.setVideoURI(Uri.parse(адрес));

        вид.setOnPreparedListener(п -> вид.start());
        вид.setOnErrorListener((п, что, ещё) -> {
            Toast.makeText(this, "Could not play the video", Toast.LENGTH_LONG).show();
            finish();
            return true;
        });

        findViewById(R.id.player_close).setOnClickListener(в -> finish());
    }
}
