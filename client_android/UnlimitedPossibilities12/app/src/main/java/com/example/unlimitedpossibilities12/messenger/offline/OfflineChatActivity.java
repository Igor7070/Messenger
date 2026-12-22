package com.example.unlimitedpossibilities12.messenger.offline;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaRecorder;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.unlimitedpossibilities12.R;
import com.example.unlimitedpossibilities12.messenger.LocalTranslationBinder;
import com.example.unlimitedpossibilities12.messenger.LocalTranslator;
import com.example.unlimitedpossibilities12.messenger.SecretText;
import com.example.unlimitedpossibilities12.messenger.SecretTranslationDialogFragment;
import com.google.android.gms.nearby.connection.Payload;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class OfflineChatActivity extends AppCompatActivity
        implements OfflineChatAdapter.OnFileClickListener,
        OfflineChatAdapter.OnMessageLongClickListener {

    public static final String EXTRA_ENDPOINT_ID = "endpoint_id";
    public static final String EXTRA_USER_NAME = "user_name";
    public static final String EXTRA_IS_RECONNECT = "is_reconnect";

    private NearbyManager nearbyManager;
    private OfflineChatStorage chatStorage;
    private OfflineAvatarStorage avatarStorage;

    private String endpointId;
    private String userName;
    private boolean isReconnect = false;

    private RecyclerView chatRecyclerView;
    private EditText messageInput;
    private ImageView sendIcon;
    private ImageView micIcon;
    private TextView statusText;

    private LinearLayout attachmentPreviewContainer;
    private ImageView attachmentPreview;
    private ImageView btnRemoveAttachment;
    private ImageView partnerAvatarView;
    private ImageView btnCallOffline;

    private final List<OfflineMessage> messages = new ArrayList<>();
    private OfflineChatAdapter chatAdapter;

    private boolean isConnected = false; // только для подписи online/offline; для действий — isPeerConnected()
    private Uri pendingImageUri = null;
    private String lastReceivedFileName = null;
    private String lastReceivedFileMessageId = null;
    private boolean isRecording = false;

    private MediaRecorder mediaRecorder;
    private File audioFile;

    private static final int PICK_IMAGE_REQUEST = 1001;
    private static final int AUDIO_PERMISSION_REQUEST_CODE = 200;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_offline_chat);

        // 1. Данные из Intent
        endpointId = getIntent().getStringExtra(EXTRA_ENDPOINT_ID);
        userName = getIntent().getStringExtra(EXTRA_USER_NAME);
        isReconnect = getIntent().getBooleanExtra(EXTRA_IS_RECONNECT, false);

        // 2. Инициализация Views
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        getSupportActionBar().setDisplayShowTitleEnabled(false);

        TextView chatTitle = findViewById(R.id.chat_title);
        if (chatTitle != null) {
            String displayName = (userName != null && !userName.isEmpty()) ? userName : "Unknown";
            chatTitle.setText("Chat with " + displayName);
        }

        statusText = findViewById(R.id.status_text);
        chatRecyclerView = findViewById(R.id.chat_recycler_view);
        messageInput = findViewById(R.id.message_input);
        sendIcon = findViewById(R.id.send_icon);
        micIcon = findViewById(R.id.mic_icon);
        videoIcon = findViewById(R.id.video_icon);
        if (videoIcon != null) videoIcon.setOnClickListener(в -> снятьРолик());

        attachmentPreviewContainer = findViewById(R.id.attachment_preview_container);
        attachmentPreview = findViewById(R.id.attachment_preview);
        btnRemoveAttachment = findViewById(R.id.btn_remove_attachment);
        partnerAvatarView = findViewById(R.id.partner_avatar);

        btnCallOffline = findViewById(R.id.btn_call_offline);
        if (btnCallOffline != null) {
            btnCallOffline.setOnClickListener(v -> startOfflineCall());
        }

        // 3. Инициализация объектов
        chatStorage = new OfflineChatStorage(this);
        avatarStorage = new OfflineAvatarStorage(this);
        nearbyManager = new NearbyManager(this);

        // 4. Загружаем аватар для тулбара
        loadPartnerAvatar();

        // 5. Создаём адаптер
        Uri partnerAvatarUri = (avatarStorage != null && endpointId != null)
                ? avatarStorage.найти(endpointId, NearbyManager.peerIdOf(endpointId), userName)
                : null;

        chatRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        /* Держим под рукой побольше готовых строк: при прокрутке вверх они
           иначе собираются заново, со снимком и подписью, прямо в кадре.
           В обычной переписке запас такой же. */
        chatRecyclerView.setItemViewCacheSize(12);

        chatAdapter = new OfflineChatAdapter(
                messages,
                this,
                this,
                partnerAvatarUri
        );
        chatRecyclerView.setAdapter(chatAdapter);
        завестиВыбор();
        завестиКружокВниз();

        // 6. Теперь можно загружать историю (после создания адаптера!)
        подтянутьПрежнююИсторию();
        loadChatHistory();

        // Глобальный listener сообщений
        chatListener = new NearbyManager.OnMessageReceivedListener() {
            @Override
            public void onMessageReceived(String fromEndpointId, String text) {
                if (!isDestroyed() && !isFinishing()) {
                    OfflineChatActivity.this.onMessageReceived(fromEndpointId, text);
                }
            }

            @Override
            public void onFileReceived(String fromEndpointId, Uri fileUri) {
                if (!isDestroyed() && !isFinishing()) {
                    OfflineChatActivity.this.onFileReceived(fromEndpointId, fileUri);
                }
            }

            @Override
            public void onAvatarReceived(String fromEndpointId, Uri avatarUri) {
                if (avatarUri == null) return;
                if (isDestroyed() || isFinishing()) {
                    Log.d("OfflineChat", "Activity уже уничтожена, пропускаем обновление аватара");
                    return;
                }

                avatarStorage.принять(fromEndpointId,
                        NearbyManager.peerIdOf(fromEndpointId),
                        fromEndpointId != null && fromEndpointId.equals(endpointId)
                                ? userName : NearbyManager.endpointName(fromEndpointId),
                        avatarUri);

                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing()) {
                        loadPartnerAvatar();
                    }
                });
            }
        };
        NearbyManager.setGlobalMessageListener(chatListener);

        // Галочки доставки: статус меняется в NearbyManager (подтверждение от
        // собеседника или отправка из очереди) — обновляем сообщение на экране
        NearbyManager.setMessageStatusListener((ep, messageId, status) -> runOnUiThread(() -> {
            if (!endpointId.equals(ep)) return;
            for (int i = 0; i < messages.size(); i++) {
                OfflineMessage m = messages.get(i);
                if (messageId.equals(m.getMessageId())) {
                    if (m.getStatus() < status) {
                        m.setStatus(status);
                        chatAdapter.notifyItemChanged(i);
                    }
                    return;
                }
            }
        }));

        nearbyManager.setOnConnectionSuccessListener(this::onConnectionSuccess);

        if (isMeshChat()) {
            // Узел за посредником: прямого соединения нет, статус — по достижимости через сеть
            isConnected = nearbyManager.isConnectedTo(endpointId);
            updateConnectionStatus(isConnected);
        } else if (isReconnect) {
            attemptReconnect();
        } else {
            // Чат мог быть открыт из «недавних» без живого соединения — не выдаём
            // желаемое за действительное, статус берём у менеджера
            isConnected = nearbyManager.isConnectedTo(endpointId);
            updateConnectionStatus(isConnected);
        }

        // Кнопки
        sendIcon.setOnClickListener(v -> sendMessage());

        // Перевод на устройстве: те же пакеты и настройки, что в секретном чате, но
        // ключ — по имени собеседника (endpointId меняется от сессии к сессии).
        translationBinder = new LocalTranslationBinder(this, translationChatKey());
        chatAdapter.setTranslationBinder(translationBinder);
        ImageView translateBtn = findViewById(R.id.btn_translate_offline);
        if (translateBtn != null) {
            translateBtn.setOnClickListener(v -> new SecretTranslationDialogFragment(translationChatKey(), (enabled, src, tgt) -> {
                translationBinder.clearCache();
                updateTranslateIconTint();
                chatAdapter.notifyDataSetChanged();
            }, "Offline chat: translation runs on this phone and works without internet. "
                    + "Language packs are downloaded once - do it while you are online.")
                    .show(getSupportFragmentManager(), "OfflineTranslation"));
            updateTranslateIconTint();
        }

        micIcon.setOnClickListener(v -> {
            if (isRecording) {
                stopRecording();
            } else {
                requestAudioPermission();
            }
        });

        // Скрепка — это drawableStart поля ввода. Нажатие по ней открывает выбор фото
        // независимо от того, введён ли уже текст (текст станет подписью к фото).
        messageInput.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                android.graphics.drawable.Drawable[] d = messageInput.getCompoundDrawables();
                android.graphics.drawable.Drawable start = d[0];
                int clipWidth = start != null ? start.getBounds().width() : 0;
                float zoneEnd = messageInput.getPaddingStart() + clipWidth + messageInput.getCompoundDrawablePadding();
                if (event.getX() <= zoneEnd) {
                    if (pendingImageUri == null) {
                        openFilePicker();
                    } else {
                        Toast.makeText(this, "Photo already attached", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }
            }
            return false;
        });

        btnRemoveAttachment.setOnClickListener(v -> removePendingImage());

        messageInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateInputIcons();
            }
            @Override
            public void afterTextChanged(Editable s) {}
        });

        updateInputIcons();
    }

    private ImageView videoIcon;

    /** Запись ролика: камера или экран — то же окно, что и в сетевой переписке. */
    private static final int ЗАПИСЬ_ВИДЕО = 9814;

    private void снятьРолик() {
        if (isMeshChat()) {
            Toast.makeText(this, "Video is direct-only for now (not over mesh)", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isPeerConnected()) {
            Toast.makeText(this, "No connection", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivityForResult(new Intent(this,
                com.example.unlimitedpossibilities12.messenger.video.VideoRecordActivity.class),
                ЗАПИСЬ_ВИДЕО);
    }

    private void updateInputIcons() {
        boolean hasText = !messageInput.getText().toString().trim().isEmpty();
        boolean hasPendingImage = pendingImageUri != null;

        /* Есть что отправить — камера уступает место: нажать её сейчас
           значило бы потерять набранное. Так же и в сетевой переписке. */
        if (videoIcon != null) {
            videoIcon.setVisibility(!isRecording && !hasText && !hasPendingImage
                    ? View.VISIBLE : View.GONE);
        }

        if (isRecording) {
            micIcon.setVisibility(View.VISIBLE);
            sendIcon.setVisibility(View.GONE);
            micIcon.setImageResource(R.drawable.ic_recording);
            micIcon.setColorFilter(0xFFEF4444);
        } else if (hasText || hasPendingImage) {
            micIcon.setVisibility(View.GONE);
            sendIcon.setVisibility(View.VISIBLE);
        } else {
            micIcon.setVisibility(View.VISIBLE);
            sendIcon.setVisibility(View.GONE);
            micIcon.setImageResource(R.drawable.ic_mic);
            micIcon.setColorFilter(0xFF94A3B8);
        }
    }

    // ==================== ЗАПИСЬ АУДИО ====================

    private void requestAudioPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, AUDIO_PERMISSION_REQUEST_CODE);
        } else {
            startRecording();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == AUDIO_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startRecording();
            } else {
                Toast.makeText(this, "Audio recording permission denied", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void startRecording() {
        if (isMeshChat()) {
            Toast.makeText(this, "Voice messages are direct-only for now (not over mesh)", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            audioFile = new File(getCacheDir(), "audio_" + System.currentTimeMillis() + ".mp3");

            mediaRecorder = new MediaRecorder();
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mediaRecorder.setOutputFile(audioFile.getAbsolutePath());

            mediaRecorder.prepare();
            mediaRecorder.start();

            isRecording = true;
            updateInputIcons();

            Toast.makeText(this, "Recording...", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Log.e("AUDIO", "Error starting recording", e);
            Toast.makeText(this, "Failed to start recording", Toast.LENGTH_SHORT).show();
            isRecording = false;
            updateInputIcons();
        }
    }

    private void stopRecording() {
        if (mediaRecorder != null) {
            try {
                mediaRecorder.stop();
                mediaRecorder.release();
                mediaRecorder = null;
            } catch (Exception e) {
                Log.e("AUDIO", "Error stopping recording", e);
            }
        }

        isRecording = false;
        updateInputIcons();

        if (audioFile != null && audioFile.exists() && audioFile.length() > 0) {
            sendAudioMessage();
        } else {
            Toast.makeText(this, "Recording is empty", Toast.LENGTH_SHORT).show();
            if (audioFile != null) audioFile.delete();
            audioFile = null;
        }
    }

    private void sendAudioMessage() {
        if (audioFile == null || !audioFile.exists() || audioFile.length() == 0) {
            Toast.makeText(this, "Audio recording is empty or missing", Toast.LENGTH_SHORT).show();

            if (audioFile != null && audioFile.exists()) {
                audioFile.delete();
            }
            audioFile = null;
            return;
        }

        Toast.makeText(this, "Sending voice message...", Toast.LENGTH_SHORT).show();

        Uri audioUri = Uri.fromFile(audioFile);

        // Отправляем файл
        sendFile(audioUri, "");

        // Важно: не удаляем файл сразу — он нужен для проигрывания своего сообщения
        // Можно удалить позже, например в onDestroy
        // audioFile = null;   // оставляем ссылку
    }

    // ==================== ОСНОВНЫЕ МЕТОДЫ (оставлены как в старом коде) ====================

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, PICK_IMAGE_REQUEST);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ЗАПИСЬ_ВИДЕО && resultCode == RESULT_OK && data != null) {
            String ролик = data.getStringExtra(
                    com.example.unlimitedpossibilities12.messenger.video.VideoRecordActivity.РОЛИК);
            if (ролик != null) отправитьРолик(new java.io.File(ролик));
            return;
        }
        if (requestCode == PICK_IMAGE_REQUEST && resultCode == RESULT_OK && data != null) {
            Uri fileUri = data.getData();
            if (fileUri != null) {
                showFilePreview(fileUri);
            }
        }
    }

    private void showFilePreview(Uri fileUri) {
        pendingImageUri = fileUri;
        attachmentPreviewContainer.setVisibility(View.VISIBLE);

        String mimeType = getContentResolver().getType(fileUri);
        if (mimeType != null && mimeType.startsWith("image/")) {
            Glide.with(this).load(fileUri).centerCrop().into(attachmentPreview);
        } else {
            attachmentPreview.setImageResource(R.drawable.ic_file);
        }
        updateInputIcons();
    }

    private void removePendingImage() {
        pendingImageUri = null;
        attachmentPreviewContainer.setVisibility(View.GONE);
        updateInputIcons();
    }

    // ===== Перевод на устройстве (офлайн-чат) =====

    private LocalTranslationBinder translationBinder;

    /** Стабильный ключ настроек перевода для этого собеседника. */
    private long translationChatKey() {
        String name = userName != null ? userName : (endpointId != null ? endpointId : "offline");
        return 0x0FF1000000000000L + (name.hashCode() & 0xFFFFFFFFL);
    }

    private void updateTranslateIconTint() {
        ImageView icon = findViewById(R.id.btn_translate_offline);
        if (icon == null || translationBinder == null) return;
        icon.setColorFilter(Color.parseColor(translationBinder.isOn() ? "#67E8F9" : "#94A3B8"));
    }

    /**
     * Если перевод включён и пакеты на месте — переводит текст на устройстве и
     * заворачивает в {"text","translated","lang"}; иначе отдаёт как есть.
     * Никогда не задерживает отправку из-за ошибки: любая проблема -> оригинал.
     */
    private void prepareOutgoingText(String text, java.util.function.Consumer<String> then) {
        long key = translationChatKey();
        String tgt = LocalTranslator.targetLanguage(this, key);
        if (!LocalTranslator.isEnabled(this, key) || tgt == null || text == null || text.isEmpty()) {
            then.accept(text);
            return;
        }
        LocalTranslator.translateToIfNeeded(text, tgt).addOnCompleteListener(t -> {
            String translated = (t.isSuccessful() && t.getResult() != null && !t.getResult().isEmpty()) ? t.getResult() : null;
            runOnUiThread(() -> then.accept(translated != null ? SecretText.wrap(text, translated, tgt) : text));
        });
    }

    private void sendMessage() {
        String text = messageInput.getText().toString().trim();
        /* Правка ждёт в строке ввода — отправка её сохраняет, как в обычной
           переписке, а не шлёт новую реплику. */
        if (правимРеплику != null) {
            сохранитьПравку(text);
            return;
        }
        if (!isPeerConnected() && pendingImageUri == null && !text.isEmpty()) {
            // Соединения нет — сообщение встанет в очередь и уйдёт, когда собеседник появится
            Toast.makeText(this, "No connection — message queued", Toast.LENGTH_SHORT).show();
        } else if (!isPeerConnected()) {
            Toast.makeText(this, "No active connection to the peer", Toast.LENGTH_SHORT).show();
            return;
        }

        if (pendingImageUri != null) {
            sendFile(pendingImageUri, text);
            removePendingImage();
            messageInput.setText(""); // подпись ушла с фото — поле ввода очищаем, как и при обычной отправке
            updateInputIcons();
        } else if (!text.isEmpty()) {
            // Создаём сообщение с уникальным ID
            OfflineMessage msg = new OfflineMessage(text, true);

            messages.add(msg);
            показатьНовое();
            увестиВниз(true);

            chatStorage.saveMessage(endpointId, msg);

            messageInput.setText("");
            updateInputIcons();

            // Перевод на устройстве до отправки: собеседник получит {"text","translated","lang"}
            prepareOutgoingText(text, prepared -> {
                if (!prepared.equals(text)) {
                    msg.setText(prepared);
                }
                String payload = msg.getMessageId() + "|" + prepared;
                // Не ушло (собеседник вне радиуса) — кладём в очередь, уйдёт само
                boolean sent = nearbyManager.sendMessage(endpointId, payload);
                if (!sent) {
                    new OfflineOutbox(this).add(endpointId, msg.getMessageId(), payload);
                    msg.setStatus(OfflineMessage.STATUS_QUEUED);
                } else {
                    msg.setStatus(OfflineMessage.STATUS_SENT);
                }
                chatStorage.updateMessage(endpointId, msg);
                int pos = messages.indexOf(msg);
                if (pos >= 0) chatAdapter.notifyItemChanged(pos);
                Log.d("SEND", (sent ? "Отправлено" : "В очередь") + " | ID: " + msg.getMessageId() + " | Текст: " + prepared);
            });
        }
    }

    private NearbyManager.OnMessageReceivedListener chatListener;

    /**
     * Есть ли связь с собеседником прямо сейчас. Спрашиваем у менеджера, а не
     * храним у себя: событие «соединение установлено» приходит в тот экземпляр,
     * который его инициировал, и до этого экрана может не дойти — тогда флаг
     * оставался ложным и, например, фото отправить было нельзя, хотя текст уходил.
     */
    private boolean isPeerConnected() {
        return nearbyManager != null && nearbyManager.isConnectedTo(endpointId);
    }

    private final android.os.Handler statusHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable statusTask = new Runnable() {
        @Override public void run() {
            boolean now = isPeerConnected();
            if (now != isConnected) {
                isConnected = now;
                updateConnectionStatus(now);
                if (now) nearbyManager.flushOutbox(); // связь появилась — отправить накопленное
                if (now) подтянутьПрежнююИсторию();   // ключ устройства узнаём при соединении
            }
            /*
             * Историю могли перенести на наш номер соединения уже после
             * того, как мы её прочли: переносит её экран офлайн-режима,
             * и когда именно — нам знать неоткуда. Поэтому просто сверяемся.
             */
            сверитьсяСХранилищем();
            statusHandler.postDelayed(this, 2000);
        }
    };

    private boolean isMeshChat() {
        return com.example.unlimitedpossibilities12.messenger.offline.mesh.MeshNode.isVirtual(endpointId);
    }

    /**
     * Снятый ролик уходит собеседнику.
     *
     * Заставку по сети не гоняем: файл и так ляжет на устройство, и кадр
     * из него возьмёт сам получатель. Через посредника (mesh) ролики, как
     * и остальные файлы, пока не ходят.
     */
    private void отправитьРолик(java.io.File ролик) {
        if (ролик == null || !ролик.exists()) return;
        if (!isPeerConnected()) {
            Toast.makeText(this, "No connection", Toast.LENGTH_SHORT).show();
            return;
        }

        OfflineMessage сообщение = new OfflineMessage(Uri.fromFile(ролик), true, false);
        сообщение.setIsVideo(true);
        сообщение.setFileName(ролик.getName());

        // Сперва мета (номер и имя), затем сам файл — как и у прочих вложений
        nearbyManager.sendMessage(endpointId,
                "___FILE___" + сообщение.getMessageId() + "|" + ролик.getName());

        messages.add(сообщение);
        показатьНовое();
        увестиВниз(true);
        chatStorage.saveMessage(endpointId, сообщение);

        try {
            nearbyManager.sendFile(endpointId, Payload.fromFile(ролик));
        } catch (Exception беда) {
            Log.e("OfflineChat", "Не вышло отправить ролик", беда);
            Toast.makeText(this, "Could not send the video", Toast.LENGTH_SHORT).show();
        }
    }

    private void sendFile(Uri fileUri, String caption) {
        if (isMeshChat()) {
            Toast.makeText(this, "Files are direct-only for now (not over mesh)", Toast.LENGTH_SHORT).show();
            return;
        }
        if (fileUri == null || !isPeerConnected()) {
            Toast.makeText(this, "No connection or the file is missing", Toast.LENGTH_SHORT).show();
            return;
        }

        String originalFileName = getRealFileName(fileUri);

        // Создаём сообщение с messageId
        String mimeType = getContentResolver().getType(fileUri);
        boolean isImage = (mimeType != null && mimeType.startsWith("image/")) ||
                originalFileName.toLowerCase().matches(".*\\.(jpg|jpeg|png|webp|gif|bmp)$");

        /* В своей переписке держим собственную копию: разрешение на
           ссылку из галереи выдаётся на один сеанс, и после перезапуска
           собственный же снимок переставал открываться. */
        OfflineMessage fileMsg = new OfflineMessage(
                OfflineFiles.keep(this, fileUri, originalFileName), true, isImage);
        /* Имя держим человеческое: у своей копии оно с меткой времени
           впереди, и в переписке у отправителя стояло именно оно. */
        fileMsg.setFileName(originalFileName);
        String messageId = fileMsg.getMessageId();

        // 1. Отправляем мета-информацию о файле (ID + имя)
        String fileInfo = "___FILE___" + messageId + "|" + originalFileName;
        nearbyManager.sendMessage(endpointId, fileInfo);

        // 2. Подпись (если есть)
        if (caption != null && !caption.isEmpty()) {
            OfflineMessage captionMsg = new OfflineMessage(caption, true);
            messages.add(captionMsg);
            показатьНовое();
            увестиВниз(true);
            chatStorage.saveMessage(endpointId, captionMsg);

            prepareOutgoingText(caption, prepared -> {
                if (!prepared.equals(caption)) {
                    captionMsg.setText(prepared);
                    chatStorage.updateMessage(endpointId, captionMsg);
                    int cpos = messages.indexOf(captionMsg);
                    if (cpos >= 0) chatAdapter.notifyItemChanged(cpos);
                }
                nearbyManager.sendMessage(endpointId, captionMsg.getMessageId() + "|" + prepared);
            });
        }

        // 3. Добавляем файл в свой чат
        messages.add(fileMsg);
        показатьНовое();
        увестиВниз(true);
        chatStorage.saveMessage(endpointId, fileMsg);

        Toast.makeText(this, "Sending: " + originalFileName, Toast.LENGTH_SHORT).show();

        // 4. Отправляем сам файл
        try {
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(fileUri, "r");
            if (pfd != null) {
                Payload payload = Payload.fromFile(pfd);
                nearbyManager.sendFile(endpointId, payload);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Failed to send the file", Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }

    private String getRealFileName(Uri uri) {
        if (uri == null) return "File";

        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {

            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) {
                    return name;
                }
            }
        } catch (Exception ignored) {}

        String path = uri.getLastPathSegment();
        if (path != null && !path.equals("null")) {
            return path;
        }

        return "File";
    }

    /**
     * История лежит под endpointId, а его Nearby выдаёт заново при каждой
     * встрече. Экран, открытый под свежим номером, показывал пустую
     * переписку, хотя она есть — под прежним номером того же устройства.
     * Сшиваем по ключу устройства, а для старых записей, у которых ключа
     * ещё нет, — по имени; ровно так же это делает экран офлайн-режима.
     */
    private boolean подтянутьПрежнююИсторию() {
        if (endpointId == null || isMeshChat()) return false;
        if (!chatStorage.getMessages(endpointId).isEmpty()) return false;
        String ключ = NearbyManager.peerIdOf(endpointId);
        OfflineRecentChats недавние = new OfflineRecentChats(this);
        boolean нашлось = false;
        for (OfflineRecentChats.RecentChat c : new java.util.ArrayList<>(недавние.getRecentChats())) {
            if (c.endpointId == null || c.endpointId.equals(endpointId)) continue;
            if (com.example.unlimitedpossibilities12.messenger.offline.mesh.MeshNode.isVirtual(c.endpointId)) continue;
            boolean поКлючу = ключ != null && ключ.equals(c.peerId);
            boolean поИмени = c.peerId == null && userName != null && userName.equals(c.name);
            if (!поКлючу && !поИмени) continue;
            if (chatStorage.getMessages(c.endpointId).isEmpty()) continue;
            chatStorage.mergeChat(c.endpointId, endpointId);
            new OfflineOutbox(this).reassign(c.endpointId, endpointId);
            недавние.replaceEndpoint(c.endpointId, endpointId, userName != null ? userName : c.name, ключ);
            Log.d("OfflineChat", "Переписка нашлась под прежним номером " + c.endpointId);
            нашлось = true;
            // не останавливаемся: у одного устройства могло остаться несколько
            // брошенных записей — с прежних встреч и с прежних имён
        }
        return нашлось;
    }


    /**
     * Переписку под нас могли сшить со стороны (экран офлайн-режима
     * переносит историю на новый номер соединения). Если в хранилище
     * сообщений больше, чем на экране, — показываем их.
     */
    private void сверитьсяСХранилищем() {
        if (endpointId == null || chatAdapter == null) return;
        final List<OfflineMessage> вХранилище = chatStorage.getMessages(endpointId);
        if (вХранилище.size() <= messages.size()) return;
        runOnUiThread(() -> {
            messages.clear();
            messages.addAll(вХранилище);
            chatAdapter.notifyDataSetChanged();
            увестиВниз(false);
        });
    }

    /**
     * Новая реплика в ленте.
     *
     * Вместе с ней перерисовываем предыдущую: прямой уголок стоит у
     * последней реплики череды, и у той, что была последней до сих пор,
     * он теперь лишний. Прежде лента трогала только новую строку, и
     * квадратных уголков набиралось подряд столько, сколько сообщений
     * пришло с открытия экрана.
     */
    /**
     * Убрать реплику из ленты.
     *
     * Вместе с ней перерисовываем соседей: уголок череды зависит от
     * того, кто стоит рядом, а после удаления рядом оказываются уже
     * другие. Прежде лента трогала только исчезнувшую строку, и
     * последняя оставшаяся реплика сидела без уголка.
     */
    private void убратьСтроку(int позиция) {
        if (позиция < 0 || позиция >= messages.size()) return;
        messages.remove(позиция);
        chatAdapter.notifyItemRemoved(позиция);
        if (позиция - 1 >= 0) chatAdapter.notifyItemChanged(позиция - 1);
        if (позиция < messages.size()) chatAdapter.notifyItemChanged(позиция);
    }

    private void показатьНовое() {
        chatAdapter.notifyItemInserted(messages.size() - 1);
        if (messages.size() >= 2) chatAdapter.notifyItemChanged(messages.size() - 2);
    }

    /* ───── Кружок «к последнему сообщению» ───── */

    private View кружокВниз;
    private android.widget.TextView счётНовых;
    private int новыхСообщений = 0;

    /** О чьём прочтении уже сказали — второй раз не повторяемся. */
    private final java.util.Set<String> сказалиОПрочтении = new java.util.HashSet<>();

    /**
     * Сказать собеседнику, что его сообщения попали нам на экран.
     *
     * Доставка на устройство — ещё не прочтение: чат может лежать закрытым,
     * а человек читать выше. Поэтому отмечаем ровно те строки, что сейчас
     * видны; остальные — когда до них долистают.
     */
    private void отметитьУвиденные() {
        if (nearbyManager == null || chatRecyclerView == null || endpointId == null) return;
        androidx.recyclerview.widget.RecyclerView.LayoutManager расклад =
                chatRecyclerView.getLayoutManager();
        if (!(расклад instanceof LinearLayoutManager)) return;
        int первая = ((LinearLayoutManager) расклад).findFirstVisibleItemPosition();
        int последняя = ((LinearLayoutManager) расклад).findLastVisibleItemPosition();
        if (первая < 0 || последняя < 0) return;
        for (int и = первая; и <= последняя && и < messages.size(); и++) {
            OfflineMessage м = messages.get(и);
            if (м == null || м.isMine() || м.isSystemMessage()) continue;
            String номер = м.getMessageId();
            if (номер == null || сказалиОПрочтении.contains(номер)) continue;
            /* Не дошло до собеседника — и запоминать нечего: скажем снова,
               когда связь вернётся и строка опять попадётся на глаза. */
            if (nearbyManager.отметитьПрочитанным(endpointId, номер)) {
                сказалиОПрочтении.add(номер);
            }
        }
    }

    /** Лента у самого конца? */
    private boolean лентаВнизу() {
        return chatRecyclerView == null || !chatRecyclerView.canScrollVertically(1);
    }

    /**
     * Своё сообщение всегда уводит ленту в конец, чужое — только если человек
     * и так стоит внизу: он мог уйти вверх читать, и дёргать его незачем.
     * Вместо прыжка на кружке загорается число.
     */
    private void увестиВниз(boolean своё) {
        if (messages.isEmpty()) return;
        if (своё || лентаВнизу()) chatRecyclerView.scrollToPosition(messages.size() - 1);
    }

    /** Завести кружок и слежение за прокруткой. */
    private void завестиКружокВниз() {
        кружокВниз = findViewById(R.id.scroll_down_box);
        счётНовых = findViewById(R.id.scroll_down_count);
        View стрелка = findViewById(R.id.scroll_down_button);
        if (кружокВниз == null || стрелка == null) return;

        стрелка.setOnClickListener(в -> {
            обнулитьСчёт();
            if (!messages.isEmpty()) chatRecyclerView.smoothScrollToPosition(messages.size() - 1);
        });

        chatRecyclerView.addOnScrollListener(
                new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(androidx.recyclerview.widget.RecyclerView список, int dx, int dy) {
                обновитьКружок();
                if (лентаВнизу()) обнулитьСчёт();
            }

            @Override
            public void onScrollStateChanged(androidx.recyclerview.widget.RecyclerView список, int состояние) {
                if (состояние == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) {
                    отметитьУвиденные();
                }
            }
        });

        /* Пришло новое, пока мы выше конца, — считаем. Историю показывают
           через notifyDataSetChanged, её сюда не заносит. */
        chatAdapter.registerAdapterDataObserver(
                new androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
            @Override
            public void onItemRangeInserted(int откуда, int сколько) {
                if (лентаВнизу()) return;
                новыхСообщений += сколько;
                обновитьКружок();
            }

            @Override
            public void onChanged() {
                обновитьКружок();
            }
        });
        обновитьКружок();
    }

    private void обнулитьСчёт() {
        новыхСообщений = 0;
        обновитьКружок();
    }

    /** Показать или спрятать кружок и число на нём. */
    private void обновитьКружок() {
        if (кружокВниз == null) return;
        boolean внизу = лентаВнизу();
        кружокВниз.setVisibility(внизу ? View.GONE : View.VISIBLE);
        if (счётНовых != null) {
            if (новыхСообщений > 0 && !внизу) {
                счётНовых.setText(новыхСообщений > 99 ? "99+" : String.valueOf(новыхСообщений));
                счётНовых.setVisibility(View.VISIBLE);
            } else {
                счётНовых.setVisibility(View.GONE);
            }
        }
    }

    private void loadChatHistory() {
        final List<OfflineMessage> history = chatStorage.getMessages(endpointId);
        /* Сперва обмеряем снимки, потом показываем переписку: иначе первый
           проход прокруткой упирается в чтение заголовков прямо в кадре.
           Меряем свежие — те, что под рукой; остальные в стороне, потом. */
        List<android.net.Uri> свежие = снимкиИз(history, 40);
        com.example.unlimitedpossibilities12.messenger.PhotoBubble.предизмерить(this, свежие,
                () -> runOnUiThread(() -> {
                    messages.addAll(history);
                    chatAdapter.notifyDataSetChanged();
                    if (!messages.isEmpty()) {
                        chatRecyclerView.scrollToPosition(messages.size() - 1);
                    }
                    com.example.unlimitedpossibilities12.messenger.PhotoBubble.предизмерить(
                            this, снимкиИз(history, Integer.MAX_VALUE), null);
                }));
    }

    /**
     * Пропорции снимков — заранее и в стороне.
     *
     * Строка со снимком должна знать свою высоту до показа, иначе при
     * прокрутке лента дёргается. Заголовки файлов читаем разом при открытии,
     * а не по одному в кадре.
     */
    private List<android.net.Uri> снимкиИз(List<OfflineMessage> откуда, int сколько) {
        List<android.net.Uri> снимки = new java.util.ArrayList<>();
        if (откуда == null) return снимки;
        for (int i = откуда.size() - 1; i >= 0 && снимки.size() < сколько; i--) {
            OfflineMessage сообщение = откуда.get(i);
            if (сообщение == null || сообщение.getFileUri() == null) continue;
            String вид = сообщение.getMimeType();
            if (вид != null && вид.startsWith("image/")) снимки.add(сообщение.getFileUri());
        }
        return снимки;
    }

    private void attemptReconnect() {
        updateConnectionStatus(false);
        if (endpointId != null) {
            nearbyManager.connectToExistingDevice(endpointId);
        }
    }

    private void onMessageReceived(String fromEndpointId, String payload) {
        Log.d("OfflineChat", "📩 Получено от " + fromEndpointId + " | Payload: " + payload);

        if (!endpointId.equals(fromEndpointId)) {
            Log.w("OfflineChat", "⚠️ Сообщение из другого чата, игнорируем");
            return;
        }

        runOnUiThread(() -> {

            // ==================== СИГНАЛЫ ЗВОНКА ====================
            if (OfflineCallManager.SIGNAL_INVITE.equals(payload)) {
                // Входящий звонок
                Intent intent = new Intent(OfflineChatActivity.this, OfflineVoiceCallActivity.class);
                intent.putExtra(OfflineVoiceCallActivity.EXTRA_ENDPOINT_ID, fromEndpointId);
                intent.putExtra(OfflineVoiceCallActivity.EXTRA_USER_NAME,
                        userName != null ? userName : "Peer");
                intent.putExtra(OfflineVoiceCallActivity.EXTRA_IS_OUTGOING, false);
                startActivity(intent);
                return;
            }

            if (OfflineCallManager.SIGNAL_ACCEPT.equals(payload)
                    || OfflineCallManager.SIGNAL_REJECT.equals(payload)
                    || OfflineCallManager.SIGNAL_END.equals(payload)
                    || OfflineCallManager.SIGNAL_BUSY.equals(payload)) {
                // Эти сигналы обрабатывает OfflineVoiceCallActivity
                return;
            }

            // ==================== КОМАНДЫ ====================
            if (payload.startsWith("___DELETE___")) {
                String messageId = payload.substring("___DELETE___".length());
                Log.d("DELETE", "🗑 Получена команда удаления | messageId = " + messageId);
                deleteMessageLocallyById(messageId);
                return;
            }

            if (payload.startsWith("___EDIT___")) {
                try {
                    String data = payload.substring("___EDIT___".length());
                    String[] parts = data.split("\\|", 2);
                    if (parts.length == 2) {
                        editMessageLocallyById(parts[0], parts[1]);
                    }
                } catch (Exception e) {
                    Log.e("EDIT", "Ошибка парсинга EDIT команды", e);
                }
                return;
            }

            // ==================== МЕТА ИНФОРМАЦИЯ ФАЙЛА ====================
            if (payload.startsWith("___FILE___")) {
                try {
                    String data = payload.substring("___FILE___".length());
                    String[] parts = data.split("\\|", 2);
                    if (parts.length == 2) {
                        lastReceivedFileMessageId = parts[0];
                        lastReceivedFileName = parts[1];
                        Log.d("FILE", "Получена мета файла → ID: " + lastReceivedFileMessageId
                                + " | Name: " + lastReceivedFileName);
                    }
                } catch (Exception e) {
                    Log.e("FILE", "Ошибка парсинга ___FILE___", e);
                }
                return;
            }

            // ==================== ОБЫЧНОЕ ТЕКСТОВОЕ СООБЩЕНИЕ ====================
            String messageId = null;
            String text = payload;

            if (payload.contains("|")) {
                String[] parts = payload.split("\\|", 2);
                if (parts.length == 2) {
                    messageId = parts[0];
                    text = parts[1];
                }
            }

            Log.d("OfflineChat", "💬 Текстовое сообщение | ID: " + messageId + " | Текст: " + text);

            OfflineMessage msg = new OfflineMessage(text, false, messageId);

            messages.add(msg);
            показатьНовое();
            увестиВниз(false);
            chatStorage.saveMessage(endpointId, msg);
            chatRecyclerView.postDelayed(this::отметитьУвиденные, 300);
        });
    }

    private void onFileReceived(String fromEndpointId, Uri fileUri) {
        runOnUiThread(() -> {
            if (fileUri == null) return;

            String fileName = (lastReceivedFileName != null) ? lastReceivedFileName : getRealFileName(fileUri);
            String fileMessageId = (lastReceivedFileMessageId != null) ? lastReceivedFileMessageId : null;

            // Очищаем
            lastReceivedFileName = null;
            lastReceivedFileMessageId = null;

            boolean isImage = false;
            boolean isAudio = false;
            boolean isVideo = false;

            if (fileName != null) {
                String lower = fileName.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                        lower.endsWith(".png") || lower.endsWith(".webp") ||
                        lower.endsWith(".gif") || lower.endsWith(".bmp")) {
                    isImage = true;
                } else if (lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
                        lower.endsWith(".aac") || lower.endsWith(".wav") ||
                        lower.endsWith(".ogg")) {
                    isAudio = true;
                } else if (lower.endsWith(".mp4") || lower.endsWith(".mov")
                        || lower.endsWith(".m4v") || lower.endsWith(".webm")) {
                    isVideo = true;
                }
            }

            /* Забираем файл себе: ссылка Nearby ведёт во временное хранилище
               сервисов Google и после перезапуска перестаёт открываться. */
            Uri своя = OfflineFiles.keep(this, fileUri, fileName);
            OfflineMessage msg = new OfflineMessage(своя, false, isImage);

            if (fileMessageId != null) {
                msg.setMessageId(fileMessageId);   // ← Самое важное для удаления
                /* Подтверждаем получение, чтобы у отправителя встали две
                   галочки: у файлов подтверждения прежде не было вовсе. */
                if (nearbyManager != null) nearbyManager.подтвердить(fromEndpointId, fileMessageId);
            }
            if (fileName != null) {
                msg.setFileName(fileName);
            }
            if (isAudio) {
                msg.setIsAudio(true);
            }
            if (isVideo) {
                msg.setIsVideo(true);
            }

            messages.add(msg);
            показатьНовое();
            увестиВниз(false);

            chatStorage.saveMessage(endpointId, msg);

            Log.d("FILE_DEBUG", "Файл добавлен | ID: " + fileMessageId
                    + " | Name: " + fileName + " | isImage=" + isImage);
        });
    }

    @Override
    public void onFileClick(Uri fileUri, String fileName, String mimeType) {
        saveReceivedFile(fileUri, fileName, mimeType);
    }

    public void saveReceivedFile(Uri sourceUri, String fileName, String mimeType) {
        if (sourceUri == null) return;

        String finalFileName = fileName;

        if (finalFileName == null || finalFileName.equals("[Файл]") || finalFileName.equals("Файл") || finalFileName.equals("[File]") || finalFileName.equals("File")) {
            finalFileName = "UP12_File_" + System.currentTimeMillis();
        }

        if (!finalFileName.contains(".")) {
            String ext = "";
            if (mimeType != null) {
                if (mimeType.contains("pdf")) ext = ".pdf";
                else if (mimeType.contains("image/")) ext = ".jpg";
                else if (mimeType.contains("text")) ext = ".txt";
                else if (mimeType.contains("application/")) ext = ".bin";
            }
            if (!ext.isEmpty()) {
                finalFileName += ext;
            } else {
                finalFileName += ".bin";
            }
        }

        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, finalFileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE,
                    mimeType != null ? mimeType : "application/octet-stream");

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/Messenger UP12");
            }

            ContentResolver resolver = getContentResolver();
            Uri targetUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);

            if (targetUri != null) {
                try (InputStream in = resolver.openInputStream(sourceUri);
                     OutputStream out = resolver.openOutputStream(targetUri)) {

                    if (in != null && out != null) {
                        byte[] buffer = new byte[8192];
                        int bytesRead;
                        while ((bytesRead = in.read(buffer)) != -1) {
                            out.write(buffer, 0, bytesRead);
                        }
                    }
                }
                Toast.makeText(this, "Saved:\n" + finalFileName, Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Failed to save the file", Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }

    public void onConnectionSuccess(String endpointIdParam) {
        isConnected = true;
        updateConnectionStatus(true);
        nearbyManager.flushOutbox(); // отправить то, что ждало этого собеседника
        /*
         * Ключ устройства приходит при соединении — прежнюю переписку
         * теперь видно. Сшить её мог и экран офлайн-режима, уже после
         * того как мы прочли историю, поэтому сверяемся с хранилищем и
         * сразу, и чуть погодя: кто успел первым — неважно.
         */
        подтянутьПрежнююИсторию();
        сверитьсяСХранилищем();
        statusHandler.postDelayed(this::сверитьсяСХранилищем, 1500);
        /* Пока связи не было, сказать о прочтении было некому — говорим
           теперь: то, что на экране, собеседник уже видел прочитанным. */
        statusHandler.postDelayed(this::отметитьУвиденные, 1800);
    }

    private void updateConnectionStatus(boolean connected) {
        if (statusText == null) return;
        runOnUiThread(() -> {
            if (connected) {
                statusText.setText("online");
                statusText.setTextColor(0xFF34D399);
            } else {
                statusText.setText("offline");
                statusText.setTextColor(0xFF94A3B8);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Вернулись из звонка или свернутого состояния — приём сообщений снова наш
        if (chatListener != null) NearbyManager.setGlobalMessageListener(chatListener);
        // И то, что на экране, считается увиденным.
        if (chatRecyclerView != null) chatRecyclerView.postDelayed(this::отметитьУвиденные, 400);
        подтянутьПрежнююИсторию();
        сверитьсяСХранилищем();
        statusHandler.removeCallbacks(statusTask);
        statusHandler.post(statusTask);
    }

    @Override
    protected void onPause() {
        super.onPause();
        statusHandler.removeCallbacks(statusTask);
    }

    @Override
    protected void onDestroy() {
        // Снимаем глобальный listener — ОЧЕНЬ ВАЖНО!
        if (NearbyManager.getGlobalMessageListener() == chatListener) NearbyManager.setGlobalMessageListener(null);
        NearbyManager.setMessageStatusListener(null);

        if (mediaRecorder != null) {
            try {
                mediaRecorder.release();
            } catch (Exception ignored) {}
            mediaRecorder = null;
        }

        if (chatAdapter != null) {
            chatAdapter.releasePlayer();
        }

        super.onDestroy();
    }

    /*
     * Нажатие на реплику — меню над ней, как в обычной переписке: там
     * короткое нажатие открывает меню, а долгое начинает выбор нескольких.
     * В офлайне прежде было наоборот: меню по долгому, выбора не было вовсе.
     */
    @Override
    public void onMessageLongClick(OfflineMessage message, int position) {
        показатьМенюРеплики(message, position, chatRecyclerView);
    }

    /**
     * Меню реплики — окошком над ней, как в обычной переписке.
     *
     * Прежде здесь было окно посреди экрана с заголовком «Message» и
     * затемнением всего остального; в обычной переписке меню всплывает у
     * самого пузыря. Берём то же окошко (ListPopupWindow), ту же подложку
     * и те же цвета пунктов.
     */
    private void показатьМенюРеплики(OfflineMessage message, int position, View откуда) {
        if (message == null || message.isSystemMessage() || откуда == null) return;

        java.util.List<com.example.unlimitedpossibilities12.messenger.popupMenu.PopupMenuItem> пункты =
                new java.util.ArrayList<>();
        if (!текстРеплики(message).isEmpty()) {
            пункты.add(new com.example.unlimitedpossibilities12.messenger.popupMenu.PopupMenuItem(
                    "Copy", null, 0xFFE2E8F0));
        }
        if (можноПравить(message)) {
            пункты.add(new com.example.unlimitedpossibilities12.messenger.popupMenu.PopupMenuItem(
                    "Edit", null, 0xFFE2E8F0));
        }
        пункты.add(new com.example.unlimitedpossibilities12.messenger.popupMenu.PopupMenuItem(
                "Delete", null, 0xFFFF6B6B));

        android.widget.ListPopupWindow меню = new android.widget.ListPopupWindow(this);
        меню.setAnchorView(откуда);
        меню.setModal(true);
        меню.setDropDownGravity(android.view.Gravity.END);
        меню.setWidth(520);
        меню.setVerticalOffset(8);
        меню.setBackgroundDrawable(
                androidx.core.content.ContextCompat.getDrawable(this, R.drawable.popup_menu_background));
        меню.setAdapter(new com.example.unlimitedpossibilities12.messenger.popupMenu.PopupMenuAdapter(
                this, пункты));
        меню.setOnItemClickListener((родитель, вид, какой, номер) -> {
            String что = пункты.get(какой).title;
            if ("Copy".equals(что)) {
                скопировать(java.util.Collections.singletonList(message));
            } else if ("Edit".equals(что)) {
                editMessage(message, position);
            } else {
                спроситьИУбрать(java.util.Collections.singletonList(message));
            }
            меню.dismiss();
        });
        меню.show();
    }

    /* ───── Выбор нескольких реплик ───── */

    private final java.util.LinkedHashSet<String> выбранные = new java.util.LinkedHashSet<>();
    private View полосаВыбора;
    private TextView счётВыбранных;

    /**
     * Завести полосу выбора и связать её с лентой.
     *
     * Устроено как в обычной переписке: долгое нажатие начинает выбор,
     * дальше нажатия ставят и снимают отметки, а сверху встаёт полоса со
     * счётом и действиями.
     */
    private void завестиВыбор() {
        полосаВыбора = findViewById(R.id.selection_bar);
        счётВыбранных = findViewById(R.id.selection_count);
        if (полосаВыбора == null) return;

        if (chatRecyclerView.getItemAnimator()
                instanceof androidx.recyclerview.widget.SimpleItemAnimator) {
            /* Строка меняет лишь подсветку — мигать ей незачем. */
            ((androidx.recyclerview.widget.SimpleItemAnimator) chatRecyclerView.getItemAnimator())
                    .setSupportsChangeAnimations(false);
        }
        findViewById(R.id.selection_close).setOnClickListener(в -> закончитьВыбор());
        findViewById(R.id.selection_copy).setOnClickListener(в -> скопировать(выбранныеРеплики()));
        findViewById(R.id.selection_edit).setOnClickListener(в -> правитьВыбранное());
        findViewById(R.id.selection_delete).setOnClickListener(в -> спроситьИУбрать(выбранныеРеплики()));

        chatAdapter.setMessageClickListener(this::показатьМенюРеплики);

        chatAdapter.setВыбор(new OfflineChatAdapter.ВыборРеплик() {
            @Override
            public void начать(OfflineMessage реплика) {
                выбранные.clear();
                выбранные.add(реплика.getMessageId());
                показатьПолосу();
                освежитьВидимые();   // слева у всех появился кружок
            }

            @Override
            public void переключить(OfflineMessage реплика) {
                if (!выбранные.remove(реплика.getMessageId())) выбранные.add(реплика.getMessageId());
                if (выбранные.isEmpty()) {
                    закончитьВыбор();
                } else {
                    показатьПолосу();
                    обновитьСтроку(реплика.getMessageId());
                }
            }

            @Override
            public boolean идёт() { return !выбранные.isEmpty(); }

            @Override
            public boolean выбрано(OfflineMessage реплика) {
                return выбранные.contains(реплика.getMessageId());
            }
        });
    }

    private java.util.List<OfflineMessage> выбранныеРеплики() {
        java.util.List<OfflineMessage> что = new java.util.ArrayList<>();
        for (OfflineMessage м : messages) {
            if (м.getMessageId() != null && выбранные.contains(м.getMessageId())) что.add(м);
        }
        return что;
    }

    /** Показать полосу и обновить на ней счёт и доступные действия. */
    private void показатьПолосу() {
        if (полосаВыбора == null) return;
        полосаВыбора.setVisibility(View.VISIBLE);
        счётВыбранных.setText("Selected " + выбранные.size());
        /* Править можно только одну свою текстовую реплику. */
        java.util.List<OfflineMessage> что = выбранныеРеплики();
        boolean можно = что.size() == 1 && можноПравить(что.get(0));
        findViewById(R.id.selection_edit).setVisibility(можно ? View.VISIBLE : View.GONE);
    }

    private void закончитьВыбор() {
        if (выбранные.isEmpty()
                && (полосаВыбора == null || полосаВыбора.getVisibility() != View.VISIBLE)) {
            return;
        }
        выбранные.clear();
        if (полосаВыбора != null) полосаВыбора.setVisibility(View.GONE);
        освежитьВидимые();   // кружки слева убрались
    }

    /**
     * Освежить то, что сейчас на виду.
     *
     * Когда выбор начинается и когда кончается, меняются все строки разом:
     * слева появляется и исчезает кружок, входящие отходят правее. Строки,
     * ушедшие за край, лежат в запасе списка и вернулись бы как есть —
     * поэтому запас опустошаем.
     */
    private void освежитьВидимые() {
        if (chatAdapter == null || chatRecyclerView == null) return;
        androidx.recyclerview.widget.LinearLayoutManager хозяин =
                (androidx.recyclerview.widget.LinearLayoutManager) chatRecyclerView.getLayoutManager();
        if (хозяин == null) return;
        chatRecyclerView.setItemViewCacheSize(0);
        chatRecyclerView.setItemViewCacheSize(12);
        int от = Math.max(0, хозяин.findFirstVisibleItemPosition() - 12);
        int до = Math.min(chatAdapter.getItemCount() - 1, хозяин.findLastVisibleItemPosition() + 12);
        if (от < 0 || до < от) return;
        chatAdapter.notifyItemRangeChanged(от, до - от + 1);
    }

    private void обновитьСтроку(String messageId) {
        if (chatAdapter == null || messageId == null) return;
        for (int i = 0; i < messages.size(); i++) {
            if (messageId.equals(messages.get(i).getMessageId())) {
                chatAdapter.notifyItemChanged(i);
                return;
            }
        }
    }

    /** Править — только своё текстовое, и только когда выбрано одно. */
    private void правитьВыбранное() {
        java.util.List<OfflineMessage> что = выбранныеРеплики();
        if (что.size() != 1) return;
        OfflineMessage одно = что.get(0);
        int позиция = messages.indexOf(одно);
        закончитьВыбор();
        if (позиция >= 0) editMessage(одно, позиция);
    }

    private boolean можноПравить(OfflineMessage м) {
        return м != null && м.isMine() && !м.isSystemMessage()
                && !м.isImage() && !м.isFile() && !м.isAudio()
                && !текстРеплики(м).isEmpty();
    }

    /** Текст реплики для буфера и для правки: без служебной обёртки перевода. */
    private String текстРеплики(OfflineMessage м) {
        if (м == null) return "";
        String сырой = м.getText();
        if (сырой == null || сырой.isEmpty()) {
            String подпись = м.getCaption();
            return подпись == null ? "" : подпись;
        }
        String чистый = SecretText.parse(сырой).text;
        return чистый == null ? "" : чистый;
    }

    /** Скопировать — по строке на реплику, в том порядке, в каком идут. */
    private void скопировать(java.util.List<OfflineMessage> что) {
        StringBuilder сб = new StringBuilder();
        for (OfflineMessage м : что) {
            String текст = текстРеплики(м);
            if (текст.isEmpty()) continue;
            if (сб.length() > 0) сб.append('\n');
            сб.append(текст);
        }
        if (сб.length() == 0) {
            Toast.makeText(this, "Nothing to copy", Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.ClipboardManager буфер =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        буфер.setPrimaryClip(android.content.ClipData.newPlainText("messages", сб.toString()));
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        закончитьВыбор();
    }

    /** Первое «назад» снимает выбор, а не закрывает переписку. */
    @Override
    public void onBackPressed() {
        if (!выбранные.isEmpty()) {
            закончитьВыбор();
            return;
        }
        super.onBackPressed();
    }

    // ====================== УДАЛЕНИЕ СООБЩЕНИЯ ======================

    /**
     * Спросить, у кого убирать, и убрать.
     *
     * Прежде выбора не было: удаление всегда уходило собеседнику, если он
     * был рядом, и не уходило вовсе, если не был. Теперь как в обычной
     * переписке — галочка «и у собеседника», а если его рядом нет, команда
     * ждёт встречи в той же очереди, что и неотправленные реплики.
     */
    private void спроситьИУбрать(java.util.List<OfflineMessage> что) {
        if (что == null || что.isEmpty()) return;
        android.widget.CheckBox уОбоих = new android.widget.CheckBox(this);
        уОбоих.setText("Also delete for the other side");
        уОбоих.setTextColor(0xFFE2E8F0);
        int отступ = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout обёртка = new android.widget.FrameLayout(this);
        обёртка.setPadding(отступ, отступ / 2, отступ, 0);
        обёртка.addView(уОбоих);
        final java.util.List<OfflineMessage> список = new java.util.ArrayList<>(что);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.AlertDialog_UP12)
                .setTitle(список.size() > 1 ? "Delete messages" : "Delete message")
                .setMessage(список.size() > 1
                        ? "Are you sure you want to delete " + список.size() + " messages?"
                        : "Are you sure you want to delete this message?")
                .setView(обёртка)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (окно, кнопка) -> убрать(список, уОбоих.isChecked()))
                .show();
    }

    private void убрать(java.util.List<OfflineMessage> что, boolean уОбоих) {
        for (OfflineMessage м : что) {
            String номер = м.getMessageId();
            int позиция = -1;
            for (int i = 0; i < messages.size(); i++) {
                if (messages.get(i) == м
                        || (номер != null && номер.equals(messages.get(i).getMessageId()))) {
                    позиция = i;
                    break;
                }
            }
            if (позиция >= 0) убратьСтроку(позиция);
            chatStorage.deleteMessage(endpointId, номер);
            if (уОбоих) послатьУдаление(номер);
        }
        закончитьВыбор();
        Toast.makeText(this, что.size() > 1 ? "Messages deleted" : "Message deleted",
                Toast.LENGTH_SHORT).show();
    }

    /** Команда собеседнику — сразу, а некому отдать, так в очередь до встречи. */
    private void послатьУдаление(String messageId) {
        if (messageId == null) return;
        String команда = "___DELETE___" + messageId;
        OfflineOutbox очередь = new OfflineOutbox(this);
        /* Правку этой реплики слать уже некуда — её самой не будет. */
        очередь.remove("edit:" + messageId);
        /* Реплика ещё ждала отправки — собеседник её и не видел: просто
           вынимаем из очереди, команда об удалении ни к чему. */
        for (OfflineOutbox.Item ждёт : очередь.all()) {
            if (messageId.equals(ждёт.messageId)) {
                очередь.remove(messageId);
                Log.d("DELETE", "📭 Реплика не ушла — убрали из очереди, команда не нужна");
                return;
            }
        }
        if (isPeerConnected()) {
            Log.d("DELETE", "📤 Отправляем команду удаления: " + команда);
            nearbyManager.sendMessage(endpointId, команда);
        } else {
            Log.d("DELETE", "📭 Собеседника рядом нет — удаление ждёт встречи");
            очередь.add(endpointId, "del:" + messageId, команда);
        }
    }

    // ====================== РЕДАКТИРОВАНИЕ СООБЩЕНИЯ ======================
    /**
     * Правка реплики — в поле ввода, как в обычной переписке.
     *
     * Прежде здесь открывалось окно «Edit message» посреди экрана; в обычной
     * переписке правка просто подставляется в строку ввода, а отправка её
     * сохраняет. Делаем так же, чтобы руки помнили одно движение.
     */
    private void editMessage(OfflineMessage oldMessage, int position) {
        if (oldMessage == null) return;
        // В хранилище текст может лежать обёрткой {"text","translated","lang"} —
        // править человек должен свою фразу, а не служебный JSON
        String своё = SecretText.parse(oldMessage.getText()).text;
        правимРеплику = oldMessage;
        правимМесто = position;
        messageInput.setText(своё);
        messageInput.setSelection(своё.length());
        messageInput.requestFocus();
        android.view.inputmethod.InputMethodManager клавиатура =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (клавиатура != null) {
            клавиатура.showSoftInput(messageInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
        updateInputIcons();
    }

    /** Правимая сейчас реплика и её место в ленте; null — ничего не правим. */
    private OfflineMessage правимРеплику;
    private int правимМесто = -1;

    /** Сохранить правку: обновить у себя и донести до собеседника. */
    private void сохранитьПравку(String newText) {
        final OfflineMessage oldMessage = правимРеплику;
        final int position = правимМесто;
        правимРеплику = null;
        правимМесто = -1;
        messageInput.setText("");
        updateInputIcons();
        if (oldMessage == null) return;

        final String plainOld = SecretText.parse(oldMessage.getText()).text;
        if (newText.isEmpty() || newText.equals(plainOld)) {
            Log.d("EDIT", "Отмена редактирования (текст не изменился)");
            return;
        }

        final String messageId = oldMessage.getMessageId();
        Log.d("EDIT", "✏ Редактируем сообщение | messageId = " + messageId
                + " | Старый текст: " + plainOld + " | Новый текст: " + newText);

        // Правленый текст переводим заново, чтобы у собеседника обновился и перевод
        prepareOutgoingText(newText, prepared -> {
            oldMessage.setText(prepared);
            if (position >= 0 && position < messages.size()) {
                chatAdapter.notifyItemChanged(position);
            } else {
                chatAdapter.notifyDataSetChanged();
            }
            chatStorage.updateMessage(endpointId, oldMessage);

            /* Собеседнику — сразу, а некому отдать, так в очередь до
               встречи: прежде правка в разлуке пропадала, и у него
               навсегда оставалась прежняя строка. */
            String command = "___EDIT___" + messageId + "|" + prepared;
            if (isPeerConnected()) {
                Log.d("EDIT", "📤 Отправляем команду редактирования: " + command);
                nearbyManager.sendMessage(endpointId, command);
            } else {
                Log.d("EDIT", "📭 Собеседника рядом нет — правка ждёт встречи");
                OfflineOutbox очередь = new OfflineOutbox(this);
                /* Новая правка отменяет прежнюю: очередь пускает по
                   одной записи на ключ, иначе ушла бы устаревшая. */
                очередь.remove("edit:" + messageId);
                /* Даже если сама реплика ещё в очереди, правку шлём
                   следом: в очереди лежит строка, какой она была при
                   отправке, и собеседник получил бы прежний текст.
                   Очередь уходит по порядку — сперва реплика, потом
                   правка. */
                очередь.add(endpointId, "edit:" + messageId, command);
            }

            Toast.makeText(this, "Message edited", Toast.LENGTH_SHORT).show();
        });
    }

    // ====================== ЛОКАЛЬНАЯ ОБРАБОТКА КОМАНД ======================

    // Удаление по messageId (приходит от собеседника)
    private void deleteMessageLocallyById(String messageId) {
        Log.d("DELETE", "🗑 Получена команда удаления | messageId = " + messageId
                + " | Всего сообщений в чате: " + messages.size());

        for (int i = 0; i < messages.size(); i++) {
            OfflineMessage msg = messages.get(i);
            String currentId = msg.getMessageId();

            Log.v("DELETE", "Сравниваем: " + currentId + " == " + messageId);

            if (currentId != null && currentId.equals(messageId)) {
                Log.d("DELETE", "✅ Сообщение найдено! Удаляем позицию " + i);

                String text = msg.getText();
                убратьСтроку(i);
                chatStorage.deleteMessage(endpointId, messageId);

                Toast.makeText(this, "Message deleted", Toast.LENGTH_SHORT).show();
                Log.d("DELETE", "✅ Успешно удалено локально: " + text);
                return;
            }
        }

        Log.w("DELETE", "❌ Сообщение с messageId = " + messageId + " НЕ НАЙДЕНО в чате!");
    }

    // Редактирование по messageId (приходит от собеседника)
    private void editMessageLocallyById(String messageId, String newText) {
        Log.d("EDIT", "✏ Получена команда редактирования | messageId = " + messageId
                + " | Новый текст: " + newText);

        for (int i = 0; i < messages.size(); i++) {
            OfflineMessage msg = messages.get(i);
            String currentId = msg.getMessageId();

            if (currentId != null && currentId.equals(messageId)) {
                Log.d("EDIT", "✅ Сообщение найдено! Изменяем текст");

                msg.setText(newText);
                chatAdapter.notifyItemChanged(i);
                chatStorage.updateMessage(endpointId, msg);

                Toast.makeText(this, "Message updated", Toast.LENGTH_SHORT).show();
                Log.d("EDIT", "✅ Сообщение успешно отредактировано локально");
                return;
            }
        }

        Log.w("EDIT", "❌ Сообщение с messageId = " + messageId + " НЕ НАЙДЕНО!");
    }

    /**
     * Снимок собеседника в шапке, а если его нет — буква имени в кружке,
     * как везде в приложении. Прежде здесь оставался пустой серый круг:
     * букву собирались нарисовать, да так и не нарисовали.
     */
    private void loadPartnerAvatar() {
        if (partnerAvatarView == null || endpointId == null) return;

        android.graphics.drawable.Drawable буква =
                new com.example.unlimitedpossibilities12.messenger.LetterAvatarDrawable(
                        userName == null || userName.trim().isEmpty()
                                ? "?" : userName.trim().substring(0, 1).toUpperCase());

        Uri avatarUri = avatarStorage.найти(endpointId, NearbyManager.peerIdOf(endpointId), userName);
        partnerAvatarView.setBackground(null);
        if (avatarUri != null) {
            Glide.with(this)
                    .load(avatarUri)
                    .circleCrop()
                    .placeholder(буква)
                    .error(буква)
                    .into(partnerAvatarView);
        } else {
            partnerAvatarView.setImageDrawable(буква);
        }
    }

    private void startOfflineCall() {
        if (isMeshChat()) {
            Toast.makeText(this, "Calls are direct-only for now (not over mesh)", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isPeerConnected()) {
            Toast.makeText(this, "No connection to the peer", Toast.LENGTH_SHORT).show();
            return;
        }

        if (endpointId == null || endpointId.isEmpty()) {
            Toast.makeText(this, "Error: no endpointId", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent intent = new Intent(this, OfflineVoiceCallActivity.class);
        intent.putExtra(OfflineVoiceCallActivity.EXTRA_ENDPOINT_ID, endpointId);
        intent.putExtra(OfflineVoiceCallActivity.EXTRA_USER_NAME, userName != null ? userName : "Peer");
        intent.putExtra(OfflineVoiceCallActivity.EXTRA_IS_OUTGOING, true);
        startActivity(intent);
    }
}
