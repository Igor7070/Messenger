package com.example.unlimitedpossibilities12.messenger.video;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.MediaMetadataRetriever;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.example.unlimitedpossibilities12.R;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Запись видеосообщения: сперва выбор, потом запись, потом просмотр.
 *
 * Просмотр здесь не украшение. Голосовое, записанное мимо, человек
 * переслушает и переживёт; снятое мимо видео — это лицо и комната, и
 * отправлять такое без возможности переснять нельзя.
 *
 * Отдаёт вызвавшему два пути: сам ролик и его первый кадр. Кадр снимаем
 * здесь же — иначе лента тянула бы ролик целиком ради заставки.
 */
public class VideoRecordActivity extends AppCompatActivity {

    private static final String TAG = "VideoRecordActivity";
    public static final String РОЛИК = "video";
    public static final String ОБЛОЖКА = "poster";
    public static final String ЭКРАН_ЛИ = "isScreen";

    /** Просьба снимать строже: для секретной переписки. */
    public static final String СТРОЖЕ = "stricter";

    private static final int ПРЕДЕЛ_КАМЕРЫ = 60;       // секунд
    private static final long ПРЕДЕЛ_БАЙТ = 25L * 1024 * 1024;

    /*
      В секретной переписке файл лежит на сервере зашифрованным, и собеседник
      качает его целиком, прежде чем увидит хоть кадр: перемотки по ходу
      загрузки там нет и быть не может. Двадцать пять мегабайт по мобильной
      связи — это минута немого ожидания, поэтому потолки ниже.
     */
    private static final int ПРЕДЕЛ_КАМЕРЫ_СТРОГО = 30;
    private static final long ПРЕДЕЛ_БАЙТ_СТРОГО = 15L * 1024 * 1024;

    private boolean строже = false;

    private int потолокКамеры() {
        return строже ? ПРЕДЕЛ_КАМЕРЫ_СТРОГО : ПРЕДЕЛ_КАМЕРЫ;
    }

    private long потолокБайт() {
        return строже ? ПРЕДЕЛ_БАЙТ_СТРОГО : ПРЕДЕЛ_БАЙТ;
    }

    private int потолокЭкрана() {
        return строже ? 90 : ScreenRecordService.ПРЕДЕЛ_СЕКУНД;
    }
    private static final int ПРОСЬБА_СОГЛАСИЯ = 9701;
    private static final int ПРОСЬБА_РАЗРЕШЕНИЙ = 9702;

    private PreviewView глазок;
    private VideoView просмотр;
    private LinearLayout выбор;
    private LinearLayout часыКоробка;
    private TextView часы;
    private TextView слева;
    private TextView справа;
    private TextView пояснение;

    private VideoCapture<Recorder> съёмка;
    private androidx.camera.core.Preview показ;
    private ProcessCameraProvider поставщикКамер;
    private android.widget.ImageView переворот;

    /*
     * С какой камеры снимаем.
     *
     * Прежде намертво стояла фронтальная: открывалось своё лицо, и повернуть
     * объектив было нечем. Для видеосообщения чаще нужно показать то, что
     * перед тобой, поэтому начинаем с основной, а переворот — кнопкой.
     */
    private androidx.camera.core.CameraSelector камера =
            androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA;

    private Recording идётЗапись;
    private File готовый;
    private boolean экранЛи = false;

    private final Handler ход = new Handler(Looper.getMainLooper());
    private Runnable тиканье;
    private int прошло = 0;
    private BroadcastReceiver ждёмЭкран;

    @Override
    protected void onCreate(@Nullable Bundle сохранённое) {
        super.onCreate(сохранённое);
        setContentView(R.layout.activity_video_record);

        строже = getIntent() != null && getIntent().getBooleanExtra(СТРОЖЕ, false);

        глазок = findViewById(R.id.video_preview);
        просмотр = findViewById(R.id.video_review);
        выбор = findViewById(R.id.video_choice);
        часыКоробка = findViewById(R.id.video_clock_box);
        часы = findViewById(R.id.video_clock);
        слева = findViewById(R.id.video_left);
        справа = findViewById(R.id.video_right);
        пояснение = findViewById(R.id.video_screen_note);
        переворот = findViewById(R.id.video_flip);
        переворот.setOnClickListener(в -> перевернутьКамеру());

        if (строже) {
            // Пределы в секретной переписке другие — и подписи должны
            // говорить правду, иначе запись оборвётся без объяснения.
            ((android.widget.TextView) findViewById(R.id.video_camera_hint))
                    .setText("Up to " + потолокКамеры() + " seconds");
            ((android.widget.TextView) findViewById(R.id.video_screen_hint))
                    .setText("With your voice, up to " + (потолокЭкрана() / 60f == 1.5f ? "1.5" : String.valueOf(потолокЭкрана() / 60)) + " minutes");
        }

        findViewById(R.id.video_pick_camera).setOnClickListener(в -> начатьКамеру());
        findViewById(R.id.video_pick_screen).setOnClickListener(в -> начатьЭкран());
        слева.setOnClickListener(в -> налево());

        ждёмЭкран = new BroadcastReceiver() {
            @Override
            public void onReceive(Context где, Intent весть) {
                String путь = весть.getStringExtra(ScreenRecordService.ФАЙЛ);
                String беда = весть.getStringExtra(ScreenRecordService.БЕДА);
                остановитьЧасы();
                if (путь != null) {
                    готовый = new File(путь);
                    показатьЧтоВышло();
                } else {
                    Toast.makeText(VideoRecordActivity.this,
                            беда == null ? "The recording failed" : беда, Toast.LENGTH_LONG).show();
                    finish();
                }
            }
        };
        LocalBroadcastManager.getInstance(this)
                .registerReceiver(ждёмЭкран, new IntentFilter(ScreenRecordService.ГОТОВО));

        разобратьПросьбу(getIntent());
    }

    @Override
    protected void onNewIntent(Intent новое) {
        super.onNewIntent(новое);
        setIntent(новое);
        разобратьПросьбу(новое);
    }

    /** Из шторки нажали «Стоп» — заканчиваем запись и показываем снятое. */
    private void разобратьПросьбу(Intent что) {
        if (что != null && ScreenRecordService.ОСТАНОВИТЬ.equals(что.getAction())
                && ScreenRecordService.пишем) {
            ScreenRecordService.остановить(this);
        }
    }

    // ---------- камера ----------

    private void начатьКамеру() {
        экранЛи = false;
        if (!разрешеноСнимать()) {
            androidx.core.app.ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO},
                    ПРОСЬБА_РАЗРЕШЕНИЙ);
            return;
        }

        выбор.setVisibility(View.GONE);
        глазок.setVisibility(View.VISIBLE);

        com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider> будущее =
                ProcessCameraProvider.getInstance(this);
        будущее.addListener(() -> {
            try {
                ProcessCameraProvider поставщик = будущее.get();

                поставщикКамер = поставщик;

                показ = new androidx.camera.core.Preview.Builder().build();
                показ.setSurfaceProvider(глазок.getSurfaceProvider());

                // На телефоне без основной камеры (бывает у планшетов и
                // эмуляторов) берём ту, что есть, иначе привязка упадёт.
                if (!поставщик.hasCamera(камера)) {
                    камера = androidx.camera.core.CameraSelector.DEFAULT_FRONT_CAMERA;
                }

                // Среднее качество: ролик с телефона и так уходит на сервер,
                // где места немного, а разглядывать в переписке нечего сверх
                // того, что видно в SD.
                Recorder писарь = new Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.SD,
                                androidx.camera.video.FallbackStrategy.higherQualityOrLowerThan(Quality.SD)))
                        // Поток задаём сами. По умолчанию камера пишет так,
                        // как умеет железо: десять секунд вышли на 11 МБ, то
                        // есть минута не влезла бы в предел и обрывалась бы
                        // молча на двадцатой секунде.
                        .setTargetVideoEncodingBitRate(2_000_000)
                        .build();
                съёмка = VideoCapture.withOutput(писарь);

                поставщик.unbindAll();
                поставщик.bindToLifecycle(this, камера, показ, съёмка);

                переворот.setVisibility(естьОбеКамеры(поставщик) ? View.VISIBLE : View.GONE);
                навестись();
            } catch (Exception е) {
                Log.e(TAG, "Камера не открылась", е);
                Toast.makeText(this, "Could not open the camera", Toast.LENGTH_LONG).show();
                finish();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    /**
     * Кадр наведения: видно, что попадёт в ролик, и можно сменить объектив.
     *
     * Прежде запись начиналась сама, едва открывалась камера: человек не
     * успевал ни навестись, ни выбрать, чем снимать, — а первые секунды
     * ролика уходили на разглядывание собственного лица.
     */
    private void навестись() {
        справа.setText(R.string.video_record);
        справа.setVisibility(View.VISIBLE);
        справа.setOnClickListener(в -> {
            переворот.setVisibility(View.GONE);
            записыватьКамеру();
        });
    }

    @SuppressWarnings("MissingPermission") // разрешения проверены выше
    private void записыватьКамеру() {
        File файл = new File(getCacheDir(), "video_" + System.currentTimeMillis() + ".mp4");
        FileOutputOptions куда = new FileOutputOptions.Builder(файл)
                .setFileSizeLimit(потолокБайт())
                .build();

        идётЗапись = съёмка.getOutput()
                .prepareRecording(this, куда)
                .withAudioEnabled()
                .start(ContextCompat.getMainExecutor(this), событие -> {
                    if (событие instanceof VideoRecordEvent.Finalize) {
                        VideoRecordEvent.Finalize конец = (VideoRecordEvent.Finalize) событие;
                        остановитьЧасы();
                        if (конец.hasError() && конец.getError() != VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED) {
                            Log.e(TAG, "Запись с камеры не удалась: " + конец.getError());
                            Toast.makeText(this, "The recording failed", Toast.LENGTH_LONG).show();
                            finish();
                            return;
                        }
                        готовый = файл;
                        // У задней камеры первый кадр приходит с отметкой из
                        // чужого отсчёта времени — ролик объявляет себя
                        // многочасовым. Выправляем, пока он ещё наш.
                        ВремяРолика.починить(файл);
                        показатьЧтоВышло();
                    }
                });

        справа.setText(R.string.video_stop);
        справа.setVisibility(View.VISIBLE);
        справа.setOnClickListener(в -> {
            if (идётЗапись != null) идётЗапись.stop();
            идётЗапись = null;
        });
        пуститьЧасы(потолокКамеры(), () -> {
            if (идётЗапись != null) идётЗапись.stop();
            идётЗапись = null;
        });
    }

    private boolean естьОбеКамеры(ProcessCameraProvider поставщик) {
        try {
            return поставщик.hasCamera(androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA)
                    && поставщик.hasCamera(androidx.camera.core.CameraSelector.DEFAULT_FRONT_CAMERA);
        } catch (Exception е) {
            return false;
        }
    }

    /**
     * Повернуть объектив — до того, как пошла запись.
     *
     * На ходу не выйдет: перепривязка камеры обрывает источник, и запись
     * заканчивается ошибкой ERROR_SOURCE_INACTIVE — проверено на этом самом
     * телефоне. Поэтому выбор объектива живёт в кадре наведения, а с началом
     * записи кнопка уходит.
     */
    private void перевернутьКамеру() {
        if (поставщикКамер == null || съёмка == null || показ == null) return;
        if (идётЗапись != null) return;

        androidx.camera.core.CameraSelector прежняя = камера;
        камера = камера == androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA
                ? androidx.camera.core.CameraSelector.DEFAULT_FRONT_CAMERA
                : androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA;
        try {
            поставщикКамер.unbindAll();
            поставщикКамер.bindToLifecycle(this, камера, показ, съёмка);
        } catch (Exception е) {
            Log.e(TAG, "Не вышло перевернуть камеру", е);
            камера = прежняя;
            try {
                поставщикКамер.unbindAll();
                поставщикКамер.bindToLifecycle(this, камера, показ, съёмка);
            } catch (Exception ещё) {
                Log.e(TAG, "И обратно не вернулись", ещё);
            }
            Toast.makeText(this, "Could not switch the camera", Toast.LENGTH_LONG).show();
        }
    }

    private boolean разрешеноСнимать() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int просьба, String[] что, int[] ответ) {
        super.onRequestPermissionsResult(просьба, что, ответ);
        if (просьба != ПРОСЬБА_РАЗРЕШЕНИЙ) return;
        if (разрешеноСнимать()) {
            начатьКамеру();
        } else {
            Toast.makeText(this, "Camera and microphone access is needed", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    // ---------- экран ----------

    private void начатьЭкран() {
        экранЛи = true;
        MediaProjectionManager управляющий =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(управляющий.createScreenCaptureIntent(), ПРОСЬБА_СОГЛАСИЯ);
    }

    @Override
    protected void onActivityResult(int просьба, int ответ, @Nullable Intent данные) {
        super.onActivityResult(просьба, ответ, данные);
        if (просьба != ПРОСЬБА_СОГЛАСИЯ) return;
        if (ответ != Activity.RESULT_OK || данные == null) {
            finish();
            return;
        }

        ScreenRecordService.начать(this, ответ, данные);

        выбор.setVisibility(View.GONE);
        пояснение.setVisibility(View.VISIBLE);
        справа.setText(R.string.video_stop);
        справа.setVisibility(View.VISIBLE);
        справа.setOnClickListener(в -> ScreenRecordService.остановить(this));
        пуститьЧасы(потолокЭкрана(), () -> ScreenRecordService.остановить(this));

        /*
          Окно остаётся на месте. Прежде оно само уходило в тень сразу после
          согласия — мол, показывать всё равно будут не нас. Со стороны это
          выглядело так, будто приложение вышвырнуло человека на домашний
          экран, да ещё и без спроса. Запись живёт в службе и переживёт уход
          из приложения, так что выйти можно когда угодно и самому.
         */
    }

    // ---------- просмотр и отправка ----------

    private void показатьЧтоВышло() {
        // Окно могло уйти в тень на время записи экрана — поднимаем обратно.
        startActivity(new Intent(this, VideoRecordActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));

        глазок.setVisibility(View.GONE);
        пояснение.setVisibility(View.GONE);
        часыКоробка.setVisibility(View.GONE);
        переворот.setVisibility(View.GONE);
        просмотр.setVisibility(View.VISIBLE);
        просмотр.setVideoURI(Uri.fromFile(готовый));
        просмотр.setMediaController(new android.widget.MediaController(this));
        просмотр.seekTo(1);

        слева.setText(R.string.video_again);
        слева.setOnClickListener(в -> переснять());
        справа.setText(R.string.video_send);
        справа.setVisibility(View.VISIBLE);
        справа.setOnClickListener(в -> отправить());
    }

    private void переснять() {
        if (готовый != null) готовый.delete();
        готовый = null;
        просмотр.setVisibility(View.GONE);
        слева.setText(R.string.video_cancel);
        слева.setOnClickListener(в -> налево());
        справа.setVisibility(View.GONE);
        прошло = 0;
        if (экранЛи) начатьЭкран(); else начатьКамеру();
    }

    private void отправить() {
        if (готовый == null) return;
        if (готовый.length() > потолокБайт()) {
            Toast.makeText(this, "The recording is too large (over "
                    + (потолокБайт() / 1024 / 1024) + " MB)", Toast.LENGTH_LONG).show();
            return;
        }
        File кадр = снятьОбложку(готовый);
        Intent итог = new Intent()
                .putExtra(РОЛИК, готовый.getAbsolutePath())
                .putExtra(ЭКРАН_ЛИ, экранЛи);
        if (кадр != null) итог.putExtra(ОБЛОЖКА, кадр.getAbsolutePath());
        setResult(Activity.RESULT_OK, итог);
        finish();
    }

    /**
     * Первый кадр — картинкой.
     *
     * Берём не нулевую секунду, а чуть позже: в самом начале кадр часто
     * ещё чёрный, и заставка выходит пустым прямоугольником.
     */
    private File снятьОбложку(File ролик) {
        MediaMetadataRetriever читальщик = new MediaMetadataRetriever();
        try {
            читальщик.setDataSource(ролик.getAbsolutePath());
            android.graphics.Bitmap кадр = читальщик.getFrameAtTime(200_000);
            if (кадр == null) return null;
            File куда = new File(getCacheDir(), ролик.getName().replace(".mp4", ".jpg"));
            try (FileOutputStream поток = new FileOutputStream(куда)) {
                кадр.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, поток);
            }
            return куда;
        } catch (Exception е) {
            Log.w(TAG, "Обложку снять не вышло: " + е.getMessage());
            return null;
        } finally {
            try {
                читальщик.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void налево() {
        if (идётЗапись != null) {
            идётЗапись.stop();
            идётЗапись = null;
        }
        if (ScreenRecordService.пишем) ScreenRecordService.остановить(this);
        if (готовый != null) готовый.delete();
        setResult(Activity.RESULT_CANCELED);
        finish();
    }

    // ---------- часы ----------

    private void пуститьЧасы(int потолок, Runnable приКонце) {
        прошло = 0;
        часыКоробка.setVisibility(View.VISIBLE);
        часы.setText("0:00 / " + часики(потолок));
        тиканье = new Runnable() {
            @Override
            public void run() {
                прошло++;
                часы.setText(часики(прошло) + " / " + часики(потолок));
                if (прошло >= потолок) {
                    if (приКонце != null) приКонце.run();
                    return;
                }
                ход.postDelayed(this, 1000);
            }
        };
        ход.postDelayed(тиканье, 1000);
    }

    private void остановитьЧасы() {
        if (тиканье != null) ход.removeCallbacks(тиканье);
        тиканье = null;
        часыКоробка.setVisibility(View.GONE);
    }

    private static String часики(int секунды) {
        return (секунды / 60) + ":" + (секунды % 60 < 10 ? "0" : "") + (секунды % 60);
    }

    @Override
    public void onBackPressed() {
        // Кнопка «назад» на просмотре — это отказ. Снятое не должно
        // оставаться в кэше телефона, раз человек его не отправил.
        налево();
    }

    @Override
    protected void onDestroy() {
        остановитьЧасы();
        if (идётЗапись != null) идётЗапись.stop();
        LocalBroadcastManager.getInstance(this).unregisterReceiver(ждёмЭкран);
        super.onDestroy();
    }
}
