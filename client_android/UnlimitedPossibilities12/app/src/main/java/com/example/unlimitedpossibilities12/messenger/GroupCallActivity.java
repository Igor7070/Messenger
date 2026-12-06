package com.example.unlimitedpossibilities12.messenger;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.opengl.GLES20;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.unlimitedpossibilities12.R;
import com.example.unlimitedpossibilities12.api.ApiClient;
import com.example.unlimitedpossibilities12.api.User;
import com.example.unlimitedpossibilities12.messenger.notife.CallService;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.AudioSource;
import org.webrtc.AudioTrack;
import org.webrtc.Camera1Enumerator;
import org.webrtc.Camera2Enumerator;
import org.webrtc.CameraVideoCapturer;
import org.webrtc.DataChannel;
import org.webrtc.DefaultVideoDecoderFactory;
import org.webrtc.DefaultVideoEncoderFactory;
import org.webrtc.EglBase;
import org.webrtc.EglRenderer;
import org.webrtc.IceCandidate;
import org.webrtc.MediaConstraints;
import org.webrtc.MediaStream;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RTCStats;
import org.webrtc.RTCStatsReport;
import org.webrtc.RendererCommon;
import org.webrtc.RtpReceiver;
import org.webrtc.RtpSender;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.SurfaceViewRenderer;
import org.webrtc.VideoFrame;
import org.webrtc.VideoProcessor;
import org.webrtc.VideoSink;
import org.webrtc.VideoTrack;
import org.webrtc.VideoSource;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import io.reactivex.disposables.Disposable;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.Request;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import ua.naiksoftware.stomp.StompClient;

public class GroupCallActivity extends AppCompatActivity {
    private static final String TAG = "GroupCallActivity";
    private StompClient stompClient;
    private CallService callService;
    private boolean isBound = false;
    private String currentUserId;
    private int initiatorId;
    private String initiatorName;
    private ArrayList<User> participants;
    private String roomId;
    /**
     * Комната, в которой сейчас идёт общий разговор.
     *
     * Приглашение приходит и тому, кто уже перешёл сюда из разговора
     * вдвоём: с него начинается знакомство в комнате. Звонить ему при
     * этом не нужно — служба сверяет комнату с этой и молчит.
     */
    public static volatile String currentRoomId = null;
    /** Сколько раз уже ждали, пока поднимется звук, прежде чем сказать «я готов». */
    private int readyRetries = 0;

    private Map<String, PeerConnection> peerConnections;
    /**
     * По стражу на каждого собеседника.
     *
     * Групповой звонок у нас — не общий поток через сервер, а несколько
     * обычных парных соединений. Значит и защита парная: с каждым своя
     * подпись сведений о соединении, своя проверка его ключа и свой код для
     * сверки голосом. Общей выработки ключей на компанию не нужно.
     */
    private final Map<String, com.example.unlimitedpossibilities12.messenger.notife.CallGuard> guards
            = new java.util.concurrent.ConcurrentHashMap<>();
    /** Что вышло с подписью каждого: показываем под его именем. */
    private final Map<String, com.example.unlimitedpossibilities12.messenger.notife.CallGuard.State> guardStates
            = new java.util.concurrent.ConcurrentHashMap<>();
    private PeerConnectionFactory peerConnectionFactory;
    private AudioSource audioSource;
    private AudioTrack localAudioTrack;
    private AudioManager audioManager;
    private MediaPlayer ringtonePlayer;
    private boolean isWaiting = false;
    private boolean isCallStarted = false;
    private boolean isCallEnded = false;
    private boolean hasSavedCall = false; // Флаг для предотвращения дублирования сохранения звонка
    private boolean isInitiator = false;
    private Set<String> readyUsers;
    private Disposable roomSubscription;
    private boolean isStompConnected = false;
    private final List<Runnable> pendingInvites = new ArrayList<>();
    // [ДОБАВЛЕНО]: Поля для периодической проверки соединений
    private Handler connectionCheckHandler;
    private Runnable connectionCheckRunnable;

    // Для отслеживания состояния сигнализации каждого PeerConnection
    private Map<String, PeerConnection.SignalingState> signalingStates = new HashMap<>();
    // [ДОБАВЛЕНО]: Отслеживание отправленных offer для каждого пользователя
    private final Set<String> sentOffers = new HashSet<>();
    private Handler statsHandler;
    private Runnable statsRunnable;

    // UI элементы
    private TextView callTitle;
    private TextView callSubtitle;
    private TextView callTimer;
    private View endCallButton;
    private ImageView muteButton;
    private ImageView speakerButton;
    private View localVideoCard;
    private boolean micMuted = false;
    private boolean speakerOn = true;
    /** Кто говорит прямо сейчас — по уровню звука из статистики WebRTC. */
    private final java.util.Set<String> speakingUsers = new java.util.HashSet<>();
    /** Кто выключил себе микрофон — по сигналу от его телефона. */
    private final java.util.Set<String> mutedUsers = new java.util.HashSet<>();
    private Handler speakingHandler;
    private Runnable speakingRunnable;
    private RecyclerView participantsRecyclerView;
    private ParticipantsAdapter participantsAdapter;
    private Handler timerHandler;
    private Runnable timerRunnable;
    private Handler timeHandler;
    private Runnable timeRunnable;
    private long callStartTime;
    private Handler currentTimeHandler;
    private Runnable currentTimeRunnable;

    // [ДОБАВЛЕНО]: Поля для управления видео
    private boolean isVideoMode = false; // Текущий режим (аудио/видео)
    private boolean isCameraOn = false; // Состояние камеры текущего пользователя
    private volatile VideoSource videoSource; // Источник видеопотока
    private volatile VideoTrack localVideoTrack; // Локальный видеотрек
    private Map<String, VideoTrack> remoteVideoTracks; // Входящие видеотреки
    private VideoParticipantsAdapter videoParticipantsAdapter; // Адаптер для видеовкладки
    private EglBase localEglBase; // Для localVideoView
    private EglBase remoteEglBase; // Для video_grid
    private Camera1Enumerator cameraEnumerator; // Для доступа к камере
    private CameraVideoCapturer videoCapturer; // Для захвата видео
    private SurfaceTextureHelper surfaceTextureHelper; // Для обработки текстур
    private Map<String, Boolean> cameraStates; // Состояние камеры участников
    private AtomicBoolean isVideoTrackReady = new AtomicBoolean(false);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private SurfaceViewRenderer localVideoView;
    private ImageView toggleCameraButton;
    private TextView localNoVideoText; // [ДОБАВЛЕНО]
    private Map<String, RtpSender> videoTrackSenders = new HashMap<>();

    private ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            CallService.LocalBinder binder = (CallService.LocalBinder) service;
            callService = binder.getService();
            isBound = true;
            Log.d(TAG, "Connected to CallService");
            stompClient = callService.getStompClient();
            Log.d(TAG, "STOMP client: " + (stompClient != null ? "not null" : "null") + ", connected: " + (stompClient != null && stompClient.isConnected()));
            if (stompClient != null && stompClient.isConnected()) {
                isStompConnected = true;
                Log.d(TAG, "Using STOMP client from CallService");
                subscribeToRoomWithRetry(5, 1000);
                if (!isInitiator) {
                    sendSignal(createSignalJson("acceptCall", null, String.valueOf(initiatorId)));
                    Log.d(TAG, "Sent acceptCall signal after binding");
                    sendReadySignal();
                } else {
                    Log.d(TAG, "Initiator, executing pending invites");
                    for (Runnable invite : pendingInvites) {
                        invite.run();
                    }
                    pendingInvites.clear();
                }
            } else {
                Log.w(TAG, "STOMP client not available or not connected, waiting for connection");
                // Не завершаем активность, ждем подключения через subscribeToRoomWithRetry
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            isBound = false;
            callService = null;
            Log.d(TAG, "Disconnected from CallService");
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.example.unlimitedpossibilities12.messenger.notife.CallService.setCallInProgress(true); // идёт звонок — соединение держим
        setContentView(R.layout.activity_group_call);

        // Запрещаем поворот экрана
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        // Получение данных из Intent
        initiatorId = getIntent().getIntExtra("initiatorId", -1);
        initiatorName = getIntent().getStringExtra("initiatorName");
        // В полоске идущего разговора у группового звонка нет одного
        // собеседника: прежде там стояло имя позвонившего — для него самого
        // это было его собственное имя
        rememberOngoingCall(getString(R.string.call_group_connecting));
        isInitiator = getIntent().getBooleanExtra("isInitiator", false);
        roomId = getIntent().getStringExtra("roomId");
        // Отмечаемся в комнате сразу: приглашение приходит через доли
        // секунды, и прежде оно успевало поднять звонок до того, как
        // разговор заявит о себе
        currentRoomId = roomId;
        досылкаРучка.removeCallbacks(досылкаКруг);
        досылкаРучка.postDelayed(досылкаКруг, 3000);
        if (isInitiator && roomId == null) {
            roomId = UUID.randomUUID().toString();
        }
        currentUserId = String.valueOf(getSharedPreferences("prefs", MODE_PRIVATE).getInt("userId", initiatorId));
        if (currentUserId.equals(String.valueOf(-1)) && !isInitiator) {
            Log.e(TAG, "currentUserId is not set and user is not initiator. Finishing activity.");
            Toast.makeText(this, "Please log in to join the call", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        peerConnections = new HashMap<>();
        readyUsers = new HashSet<>();
        participants = new ArrayList<>();
        signalingStates = new HashMap<>();
        cameraStates = new HashMap<>();
        remoteVideoTracks = new HashMap<>();
        videoTrackSenders = new HashMap<>();

        // Получение списка участников
        ArrayList<String> recipientIds = getIntent().getStringArrayListExtra("selectedUsersIds");
        if (recipientIds == null || recipientIds.size() > 4) {
            Toast.makeText(this, "Invalid number of participants (max 4 + initiator)", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        // Инициализация UI
        callTitle = findViewById(R.id.call_title);
        callSubtitle = findViewById(R.id.call_subtitle);
        callTimer = findViewById(R.id.call_timer);
        endCallButton = findViewById(R.id.end_call_button);
        muteButton = findViewById(R.id.mute_button);
        speakerButton = findViewById(R.id.speaker_button);
        localVideoCard = findViewById(R.id.local_video_card);
        participantsRecyclerView = findViewById(R.id.participants_recycler_view);

        muteButton.setOnClickListener(v -> toggleMic());
        speakerButton.setOnClickListener(v -> toggleSpeaker());
        findViewById(R.id.minimize_button).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.add_button).setOnClickListener(v -> позватьЕщёОдного());
        paintButton(speakerButton, true);
        updateHeader();
        participantsRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        participantsAdapter = new ParticipantsAdapter(participants, userId -> {
            if (!isVideoMode) {
                toggleMode();
            }
        });
        participantsAdapter.setOnSecurityClickListener(this::showParticipantCode);
        participantsRecyclerView.setAdapter(participantsAdapter);

        // Инициализация видеоадаптера и GridLayoutManager
        localEglBase = ЗаводСвязи.egl(); // общий: его же знают кодировщик и декодировщик
        // remoteEglBase ОБЯЗАН разделять контекст с localEglBase.
        // Аппаратный видеодекодер отдаёт кадры как OES-текстуры, созданные в том
        // контексте, который передан в DefaultVideoDecoderFactory — а туда уходит
        // localEglBase. Прочитать такую текстуру можно только из контекста,
        // разделяющего с ним ресурсы. Раньше здесь был независимый EglBase.create(),
        // и рендереры сетки рисовали чужую, недоступную им текстуру: кадры
        // приходили, swapBuffers отрабатывал, счётчик Rendered рос — а в буфер
        // попадала чернота. Локальное видео работало, потому что localVideoView
        // инициализируется именно localEglBase.
        remoteEglBase = EglBase.create(localEglBase.getEglBaseContext(), EglBase.CONFIG_PLAIN); // Для video_grid
        RecyclerView videoGrid = findViewById(R.id.video_grid);
        videoGrid.setLayoutManager(new GridLayoutManager(this, 2));
        videoParticipantsAdapter = new VideoParticipantsAdapter(participants, currentUserId, remoteEglBase, enable -> toggleCamera());
        videoGrid.setAdapter(videoParticipantsAdapter);
        /* Развёрнутая плитка идёт в один столбец во всю сетку,
           свёрнутая возвращается в сетку по двое. */
        videoParticipantsAdapter.слушатьРазворот(кто -> {
            androidx.recyclerview.widget.RecyclerView.LayoutManager раскладка = videoGrid.getLayoutManager();
            if (раскладка instanceof GridLayoutManager) {
                ((GridLayoutManager) раскладка).setSpanCount(кто == null ? 2 : 1);
            }
            videoGrid.post(videoParticipantsAdapter::notifyDataSetChanged);
        });
        videoGrid.setItemViewCacheSize(participants.size());
        videoGrid.setItemAnimator(null);

        // Инициализация localVideoView и toggleCameraButton
        localVideoView = findViewById(R.id.local_video_view);
        localNoVideoText = findViewById(R.id.local_no_video_text);
        toggleCameraButton = findViewById(R.id.toggle_camera_button);

        // Добавляем SurfaceHolder.Callback для отслеживания готовности поверхности
        AtomicBoolean isSurfaceReady = new AtomicBoolean(false);
        localVideoView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                Log.d(TAG, "localVideoView: Surface created, isValid=" + holder.getSurface().isValid());
                isSurfaceReady.set(true);
                runOnUiThread(() -> {
                    localVideoView.requestLayout();
                    localVideoView.invalidate();
                    toggleCameraButton.setVisibility(View.GONE);
                                        Log.d(TAG, "localVideoView: Surface created, UI updated, toggleCameraButton visible");
                });
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                Log.d(TAG, "localVideoView: Surface changed, format=" + format + ", width=" + width + ", height=" + height);
                runOnUiThread(() -> {
                    toggleCameraButton.setVisibility(View.GONE);
                                    });
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                Log.d(TAG, "localVideoView: Surface destroyed");
                isSurfaceReady.set(false);
                runOnUiThread(() -> {
                    toggleCameraButton.setVisibility(View.GONE);
                                    });
            }
        });

        localVideoView.init(localEglBase.getEglBaseContext(), null);
        localVideoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
        localVideoView.setEnableHardwareScaler(false); // Для совместимости
        localVideoView.setMirror(true);
        localVideoView.setZOrderMediaOverlay(true); // Оставляем только это
        localVideoView.setVisibility(View.VISIBLE);
        localNoVideoText.setVisibility(View.VISIBLE);
        toggleCameraButton.setVisibility(View.GONE);
                Log.d(TAG, "Initialized localVideoView, surface valid=" + localVideoView.getHolder().getSurface().isValid());

        localVideoView.post(() -> {
            Log.d(TAG, "localVideoView size: width=" + localVideoView.getWidth() + ", height=" + localVideoView.getHeight());
            Log.d(TAG, "localVideoView surface state: isValid=" + localVideoView.getHolder().getSurface().isValid());
            toggleCameraButton.setVisibility(View.GONE);
                    });

        toggleCameraButton.setOnClickListener(v -> toggleCamera());
        // Прячем: камера включается снизу, рядом с микрофоном и трубкой
        toggleCameraButton.setVisibility(View.GONE);
        Log.d(TAG, "Initialized toggleCameraButton");

        /*
         * Нижняя кнопка «Camera» включает камеру, а не просто меняет вид.
         *
         * Прежде она лишь переключала список имён на плитки, а камеру
         * включала маленькая кнопка поверх собственной плитки — и увидеть
         * её можно было только после переключения. Человек нажимал
         * «Camera», видел свою плитку чёрной с надписью «Camera is off» и
         * решал, что кнопка сломана.
         */
        ImageView toggleModeButton = findViewById(R.id.toggle_mode_button);
        toggleModeButton.setOnClickListener(v -> toggleCameraFromBar());

        screenButton = findViewById(R.id.screen_button);
        if (screenButton != null) screenButton.setOnClickListener(v -> toggleScreen());

        // Форма плиток участников: восстанавливаем выбор с прошлого звонка
        // и вешаем переключение по кругу Auto → Wide → Tall.
        videoParticipantsAdapter.setTileMode(loadSavedTileMode());
        TextView tileModeButton = findViewById(R.id.tile_mode_button);
        updateTileModeButton();
        tileModeButton.setOnClickListener(v -> cycleTileMode());

        // Настройка рингтона
        ringtonePlayer = new MediaPlayer();
        try {
            ringtonePlayer.setDataSource("https://igor7070.github.io/Messenger/incoming_dial_tone.mp3");
            ringtonePlayer.setLooping(true);
            ringtonePlayer.prepareAsync();
            ringtonePlayer.setOnPreparedListener(mp -> {
                if (isInitiator && !isWaiting) {
                    isWaiting = true;
                    ringtonePlayer.start();
                    Log.d(TAG, "Ringtone started playing");
                }
            });
        } catch (IOException e) {
            Log.e(TAG, "Error setting up ringtone: " + e.getMessage());
        }

        // Загружаем участников и инициализируем WebRTC/аудио после
        loadParticipants(recipientIds);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (participants.size() != recipientIds.size() + 1) {
                Log.e(TAG, "Not all participants loaded, expected: " + (recipientIds.size() + 1) + ", got: " + participants.size());
                Toast.makeText(this, "Failed to load all participants", Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            Log.d(TAG, "All participants loaded: " + participants.stream().map(u -> u.getId() + ":" + u.getUsername()).collect(Collectors.joining(", ")));
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{android.Manifest.permission.RECORD_AUDIO}, 1);
            } else {
                initializeWebRTC();
                initializeAudioTrack();
                if (!isInitiator) {
                    sendReadySignal();
                }
            }
        }, 2000);

        // Привязка к сервису
        Intent serviceIntent = new Intent(this, CallService.class);
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);

        // Инициализация таймера
        timerHandler = new Handler(Looper.getMainLooper());
        callStartTime = System.currentTimeMillis();
        startSpeakingWatch();
        timerRunnable = new Runnable() {
            @Override
            public void run() {
                long duration = System.currentTimeMillis() - callStartTime;
                int minutes = (int) (duration / 1000) / 60;
                int seconds = (int) (duration / 1000) % 60;
                callTimer.setText(String.format("%02d:%02d", minutes, seconds));
                timerHandler.postDelayed(this, 1000);
            }
        };
        timerHandler.post(timerRunnable);

        // Инициализация времени
        timeHandler = new Handler(Looper.getMainLooper());
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        // Часы «Start»/«Current» и полоса графика убраны: это была отладка

        // [ДОБАВЛЕНО]: Периодическая проверка соединений
        connectionCheckHandler = new Handler(Looper.getMainLooper());
        final int[] checkCount = {0}; // Счётчик для первых трёх проверок
        connectionCheckRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isCallStarted || isCallEnded) {
                    Log.d(TAG, "Connection check skipped: isCallStarted=" + isCallStarted + ", isCallEnded=" + isCallEnded);
                    return;
                }
                Log.d(TAG, "Periodic connection check triggered, checkCount=" + checkCount[0]);
                досылатьКартинку();
                boolean hasFailedConnections = false;
                Set<String> checkedUsers = new HashSet<>();

                // Проверяем существующие PeerConnections
                for (Map.Entry<String, PeerConnection> entry : peerConnections.entrySet()) {
                    String userId = entry.getKey();
                    PeerConnection pc = entry.getValue();
                    checkedUsers.add(userId);
                    if (
                            pc.iceConnectionState() != PeerConnection.IceConnectionState.CONNECTED &&
                                    pc.iceConnectionState() != PeerConnection.IceConnectionState.COMPLETED ||
                                    pc.connectionState() == PeerConnection.PeerConnectionState.NEW ||
                                    pc.connectionState() == PeerConnection.PeerConnectionState.CONNECTING ||
                                    pc.connectionState() == PeerConnection.PeerConnectionState.FAILED
                    ) {
                        hasFailedConnections = true;
                        Log.d(TAG, "Connection with user " + userId + " not established, iceConnectionState: " + pc.iceConnectionState() + ", connectionState: " + pc.connectionState());
                    } else {
                        Log.d(TAG, "Connection with user " + userId + " established, iceConnectionState: " + pc.iceConnectionState() + ", connectionState: " + pc.connectionState());
                    }
                }

                // Проверяем участников без PeerConnections
                for (User user : participants) {
                    String userId = String.valueOf(user.getId());
                    if (!userId.equals(currentUserId) && !checkedUsers.contains(userId)) {
                        hasFailedConnections = true;
                        Log.d(TAG, "No PeerConnection for user " + userId + ", marking as failed");
                    }
                }

                if (hasFailedConnections) {
                    Log.d(TAG, "Initiating retry for failed or missing connections");
                    retryFailedConnections();
                } else {
                    Log.d(TAG, "All connections established, no retry needed");
                }

                // Увеличиваем счётчик проверок
                checkCount[0]++;
                // Первые три проверки с интервалом 4 секунды, затем каждые 10 секунд
                long nextDelay = checkCount[0] < 3 ? 4000 : 10000;
                connectionCheckHandler.postDelayed(this, nextDelay);
            }
        };
        connectionCheckHandler.postDelayed(connectionCheckRunnable, 4000); // Первая проверка через 4 секунды

        // Анимация кнопки завершения
        endCallButton.setOnClickListener(v -> {
            v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(100).withEndAction(() -> {
                v.animate().scaleX(1f).scaleY(1f).setDuration(100).start();
                endCall();
            }).start();
        });
    }

    private void loadParticipants(ArrayList<String> recipientIds) {
        int expectedParticipants = recipientIds.size() + 1; // +1 для инициатора
        List<String> allUserIds = new ArrayList<>(recipientIds);
        if (!allUserIds.contains(String.valueOf(initiatorId))) {
            allUserIds.add(String.valueOf(initiatorId));
        }

        for (String userId : allUserIds) {
            ApiClient.getApiService().getUserById(Integer.parseInt(userId)).enqueue(new Callback<User>() {
                @Override
                public void onResponse(Call<User> call, Response<User> response) {
                    if (response.isSuccessful() && response.body() != null) {
                        User user = response.body();
                        int existingIndex = -1;
                        for (int i = 0; i < participants.size(); i++) {
                            if (participants.get(i).getId() == user.getId()) {
                                existingIndex = i;
                                break;
                            }
                        }
                        if (existingIndex >= 0) {
                            participants.set(existingIndex, user);
                            participantsAdapter.notifyItemChanged(existingIndex); // Точечное обновление
                            videoParticipantsAdapter.notifyItemChanged(existingIndex); // Точечное обновление для видеоадаптера
                        } else {
                            participants.add(user);
                            refreshParticipants();
                            cameraStates.put(String.valueOf(user.getId()), false); // Инициализация состояния камеры
                            participantsAdapter.notifyItemInserted(participants.size() - 1); // Точечное добавление
                            videoParticipantsAdapter.notifyItemInserted(participants.size() - 1);
                        }
                        Log.d(TAG, "Added/Updated participant: " + user.getUsername() + ", current size: " + participants.size());
                        if (participants.size() == expectedParticipants && isInitiator) {
                            Log.d(TAG, "All participants loaded, preparing to send group call invite");
                            if (isStompConnected) {
                                sendGroupCallInvite();
                            } else {
                                Log.d(TAG, "STOMP client not connected yet, queueing invite");
                                pendingInvites.add(() -> sendGroupCallInvite());
                            }
                        }
                    } else {
                        Log.e(TAG, "Failed to fetch user " + userId + ": HTTP " + response.code());
                        if (userId.equals(String.valueOf(initiatorId))) {
                            User initiator = new User();
                            initiator.setId(initiatorId);
                            initiator.setUsername(initiatorName);
                            initiator.setAvatar(null);
                            initiator.setOnline(false);
                            int existingIndex = -1;
                            for (int i = 0; i < participants.size(); i++) {
                                if (participants.get(i).getId() == initiatorId) {
                                    existingIndex = i;
                                    break;
                                }
                            }
                            if (existingIndex >= 0) {
                                participants.set(existingIndex, initiator);
                                participantsAdapter.notifyItemChanged(existingIndex);
                                videoParticipantsAdapter.notifyItemChanged(existingIndex);
                            } else {
                                participants.add(initiator);
                                refreshParticipants();
                                cameraStates.put(String.valueOf(initiator.getId()), false);
                                participantsAdapter.notifyItemInserted(participants.size() - 1);
                                videoParticipantsAdapter.notifyItemInserted(participants.size() - 1);
                            }
                            Log.d(TAG, "Added initiator with default data: " + initiator.getUsername() + ", current size: " + participants.size());
                        }
                    }
                }

                @Override
                public void onFailure(Call<User> call, Throwable t) {
                    Log.e(TAG, "Error fetching user " + userId + ": " + t.getMessage());
                    if (userId.equals(String.valueOf(initiatorId))) {
                        User initiator = new User();
                        initiator.setId(initiatorId);
                        initiator.setUsername(initiatorName);
                        initiator.setAvatar(null);
                        initiator.setOnline(false);
                        int existingIndex = -1;
                        for (int i = 0; i < participants.size(); i++) {
                            if (participants.get(i).getId() == initiatorId) {
                                existingIndex = i;
                                break;
                            }
                        }
                        if (existingIndex >= 0) {
                            participants.set(existingIndex, initiator);
                            participantsAdapter.notifyItemChanged(existingIndex);
                            videoParticipantsAdapter.notifyItemChanged(existingIndex);
                        } else {
                            participants.add(initiator);
                            refreshParticipants();
                            cameraStates.put(String.valueOf(initiator.getId()), false);
                            participantsAdapter.notifyItemInserted(participants.size() - 1);
                            videoParticipantsAdapter.notifyItemInserted(participants.size() - 1);
                        }
                        Log.d(TAG, "Added initiator with default data on failure: " + initiator.getUsername() + ", current size: " + participants.size());
                    }
                }
            });
        }
    }

    private void initializeWebRTC() {
        try {
            // Завод один на всё приложение: см. ЗаводСвязи
            peerConnectionFactory = ЗаводСвязи.завод(this);
            Log.d(TAG, "Взят общий завод соединений");
        } catch (Exception e) {
            Log.e(TAG, "Error initializing WebRTC: " + e.getMessage(), e);
            runOnUiThread(() -> Toast.makeText(this, "Failed to initialize WebRTC", Toast.LENGTH_LONG).show());
            finish();
        }

        if (currentUserId == null) {
            Log.e(TAG, "currentUserId is undefined. Check the Intent extras.");
            finish();
        }
    }

    private void initializeAudioTrack() {
        if (localAudioTrack != null || audioSource != null) {
            Log.d(TAG, "localAudioTrack or audioSource already initialized");
            return;
        }

        // Проверка разрешения RECORD_AUDIO
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "RECORD_AUDIO permission not granted");
            runOnUiThread(() -> Toast.makeText(this, "Microphone permission required", Toast.LENGTH_LONG).show());
            endCall();
            return;
        }

        // Проверка AudioManager
        try {
            if (audioManager == null) {
                audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager.getMode() != AudioManager.MODE_IN_COMMUNICATION) {
                audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
                audioManager.setSpeakerphoneOn(true);
                int maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, maxVolume, 0);
                Log.d(TAG, "AudioManager initialized for VOICE_CALL, max volume: " + maxVolume);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error initializing AudioManager: " + e.getMessage(), e);
            runOnUiThread(() -> Toast.makeText(this, "Audio manager initialization error", Toast.LENGTH_LONG).show());
            endCall();
            return;
        }

        try {
            // Пустые MediaConstraints для минимизации конфликтов
            MediaConstraints audioConstraints = new MediaConstraints();
            Log.d(TAG, "Creating AudioSource with empty constraints");
            audioSource = peerConnectionFactory.createAudioSource(audioConstraints);
            if (audioSource == null) {
                Log.e(TAG, "Failed to create AudioSource");
                runOnUiThread(() -> Toast.makeText(this, "Failed to initialize audio", Toast.LENGTH_LONG).show());
                endCall();
                return;
            }
            Log.d(TAG, "AudioSource created successfully");

            localAudioTrack = peerConnectionFactory.createAudioTrack("audio0", audioSource);
            if (localAudioTrack == null) {
                Log.e(TAG, "Failed to create AudioTrack");
                runOnUiThread(() -> Toast.makeText(this, "Failed to initialize audio track", Toast.LENGTH_LONG).show());
                audioSource.dispose();
                audioSource = null;
                endCall();
                return;
            }
            localAudioTrack.setEnabled(true);
            Log.d(TAG, "AudioTrack created successfully: audio0");
        } catch (Exception e) {
            Log.e(TAG, "Error initializing audio: " + e.getMessage(), e);
            runOnUiThread(() -> Toast.makeText(this, "Audio initialization error", Toast.LENGTH_LONG).show());
            if (audioSource != null) {
                audioSource.dispose();
                audioSource = null;
            }
            endCall();
        }
    }

    private void subscribeToRoomWithRetry(int maxRetries, long delay) {
        if (stompClient != null && stompClient.isConnected()) {
            isStompConnected = true;
            Log.d(TAG, "STOMP client connected, subscribing to /topic/room/" + roomId);
            subscribeToRoom();
            if (isInitiator && !pendingInvites.isEmpty()) {
                Log.d(TAG, "STOMP client connected, executing pending invites");
                for (Runnable invite : pendingInvites) {
                    invite.run();
                }
                pendingInvites.clear();
            }
        } else if (maxRetries > 0) {
            Log.w(TAG, "STOMP client not connected, retrying in " + delay + "ms, attempts left: " + maxRetries);
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                subscribeToRoomWithRetry(maxRetries - 1, delay);
            }, delay);
        } else {
            Log.e(TAG, "Failed to connect to STOMP client after retries");
            Toast.makeText(this, "Failed to connect to call server", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void subscribeToRoom() {
        Log.d(TAG, "Subscribing to /topic/room/" + roomId);
        roomSubscription = stompClient.topic("/topic/room/" + roomId)
                .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            String payload = message.getPayload();
                            Log.d(TAG, "Received raw message: " + payload);
                            try {
                                JSONObject json = new JSONObject(payload);
                                handleSignal(json);
                            } catch (JSONException e) {
                                Log.e(TAG, "Error parsing message: " + e.getMessage());
                            }
                        },
                        throwable -> Log.e(TAG, "Subscription error: " + throwable.getMessage())
                );
    }

    private void checkPermissionsAndStartCall() {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{android.Manifest.permission.RECORD_AUDIO}, 1);
        } else if (!isCallStarted) {
            startCall();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 1 && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            initializeWebRTC();
            initializeAudioTrack();
            if (!isInitiator) {
                sendReadySignal();
            } else if (!isCallStarted) {
                startCall();
            }
        } else if (requestCode == 2 && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            // [ДОБАВЛЕНО]: Повторный вызов toggleCamera после получения разрешения
            toggleCamera();
        } else {
            Log.e(TAG, "Permission denied for request code " + requestCode);
            Toast.makeText(this, requestCode == 1 ? "Permission to use microphone denied" : "Permission to use camera denied", Toast.LENGTH_LONG).show();
            if (requestCode == 1) {
                endCall();
            }
        }
    }

    private void sendGroupCallInvite() {
        if (roomId == null) {
            Log.e(TAG, "Cannot send group call invite: roomId is null");
            Toast.makeText(this, "Failed to initiate call: roomId is missing", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (stompClient == null || !stompClient.isConnected()) {
            Log.w(TAG, "Cannot send group call invite: STOMP client is null or not connected");
            Toast.makeText(this, "Connecting to call server, please wait...", Toast.LENGTH_LONG).show();
            pendingInvites.add(() -> sendGroupCallInvite());
            return;
        }
        JSONObject groupCallRequest = new JSONObject();
        try {
            groupCallRequest.put("type", "group");
            groupCallRequest.put("initiatorId", String.valueOf(initiatorId));
            groupCallRequest.put("initiatorName", initiatorName);
            groupCallRequest.put("roomId", roomId);
            JSONArray recipientIds = new JSONArray();
            for (User user : participants) {
                if (user.getId() != initiatorId) {
                    recipientIds.put(String.valueOf(user.getId()));
                }
            }
            java.util.ArrayList<String> ужеТам = getIntent().getStringArrayListExtra("alreadyIn");
            groupCallRequest.put("recipientIds", recipientIds);
            Log.d(TAG, "Sending group call invite with roomId: " + roomId + ", to users: " + recipientIds.toString());

            for (User user : participants) {
                // Кого уже перевели из разговора вдвоём — тому звонить не надо
                if (ужеТам != null && ужеТам.contains(String.valueOf(user.getId()))) {
                    Log.d(TAG, "Не зовём " + user.getId() + ": он переведён из разговора вдвоём");
                    continue;
                }
                if (user.getId() != initiatorId) {
                    stompClient.send("/app/groupCall/" + user.getId(), groupCallRequest.toString())
                            .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                            .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                            .subscribe(
                                    () -> Log.d(TAG, "Group call invite sent to user " + user.getId() + " with roomId: " + roomId),
                                    throwable -> Log.e(TAG, "Error sending invite to user " + user.getId() + ": " + throwable.getMessage())
                            );
                }
            }
        } catch (JSONException e) {
            Log.e(TAG, "Error creating group call invite JSON: " + e.getMessage());
            Toast.makeText(this, "Failed to create call invite", Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Позвать ещё одного в идущий общий разговор.
     *
     * Здесь проще, чем в разговоре вдвоём: комната уже есть и все в ней.
     * Новому человеку уходит обычное приглашение, он отвечает, и с каждым
     * из нас у него складывается своё соединение со своим замком.
     */
    private void позватьЕщёОдного() {
        if (roomId == null) {
            Toast.makeText(this, "Разговор ещё не начался", Toast.LENGTH_SHORT).show();
            return;
        }
        GroupCallUserSelectionDialogFragment выбор = GroupCallUserSelectionDialogFragment.forChoosing(
                Integer.parseInt(currentUserId),
                "Add to the call",
                "They will join this conversation",
                "Add",
                1);
        выбор.setOnUsersChosenListener(выбранные -> {
            if (выбранные == null || выбранные.isEmpty()) return;
            User человек = выбранные.get(0);
            for (User свой : participants) {
                if (свой.getId() == человек.getId()) {
                    Toast.makeText(this, "Он уже в разговоре", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            if (participants.size() >= 5) {
                Toast.makeText(this, "В разговоре может быть пятеро", Toast.LENGTH_SHORT).show();
                return;
            }
            participants.add(человек);
            participantsAdapter.notifyItemInserted(participants.size() - 1);
            updateHeader();

            JSONObject приглашение = new JSONObject();
            try {
                приглашение.put("type", "group");
                приглашение.put("initiatorId", String.valueOf(initiatorId));
                приглашение.put("initiatorName", initiatorName);
                приглашение.put("roomId", roomId);
                JSONArray кому = new JSONArray();
                for (User свой : participants) {
                    if (свой.getId() != initiatorId) кому.put(String.valueOf(свой.getId()));
                }
                приглашение.put("recipientIds", кому);
            } catch (JSONException e) {
                Log.e(TAG, "Не собралось приглашение: " + e.getMessage());
                return;
            }
            if (stompClient == null || !stompClient.isConnected()) {
                Toast.makeText(this, "Нет связи с сервером звонков", Toast.LENGTH_SHORT).show();
                return;
            }
            stompClient.send("/app/groupCall/" + человек.getId(), приглашение.toString())
                    .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                    .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                    .subscribe(
                            () -> Log.d(TAG, "Позвали " + человек.getId() + " в комнату " + roomId),
                            ошибка -> Log.e(TAG, "Не позвали " + человек.getId() + ": " + ошибка.getMessage())
                    );
            /* Остальным тоже надо сказать, кого позвали: иначе
               вошедшего видит только тот, кто звал. */
            for (User свой : participants) {
                if (свой.getId() == человек.getId()) continue;
                if (String.valueOf(свой.getId()).equals(currentUserId)) continue;
                sendSignal(createSignalJson("joined", String.valueOf(человек.getId()), String.valueOf(свой.getId())));
            }
            Toast.makeText(this, человек.getUsername() + " приглашён", Toast.LENGTH_SHORT).show();
        });
        выбор.show(getSupportFragmentManager(), "AddToGroupCall");
    }

    /**
     * Прекратить гудок.
     *
     * Прежде он смолкал, только когда отзовутся все приглашённые. Если
     * одного перевели в разговор молча — такого «все готовы» не наступает
     * никогда, и заводящий слышал гудок поверх уже идущего разговора.
     * Разговор начался, как только отозвался первый.
     */
    /**
     * Сколько собеседников осталось, кроме меня.
     *
     * Прежде считали весь список и клали трубку, когда в нём остаётся
     * один. Но в этом списке у одних есть ты сам, у других нет, — и
     * разговор втроём обрывался у всех, стоило выйти одному. Пока хоть
     * кто-то остаётся, разговор продолжается.
     */
    private int осталосьСобеседников(String ушедший) {
        int счёт = 0;
        for (User свой : participants) {
            String номер = String.valueOf(свой.getId());
            if (номер.equals(String.valueOf(currentUserId))) continue;
            if (ушедший != null && номер.equals(ушедший)) continue;
            счёт++;
        }
        return счёт;
    }

    private void смолкнуть() {
        if (ringtonePlayer == null) return;
        try {
            if (ringtonePlayer.isPlaying()) {
                ringtonePlayer.pause();
                ringtonePlayer.seekTo(0);
            }
        } catch (IllegalStateException ошибка) {
            Log.w(TAG, "Гудок уже остановлен: " + ошибка.getMessage());
        }
    }

    private void startCall() {
        currentRoomId = roomId;
        if (isCallStarted) {
            Log.d(TAG, "Call already started, ignoring");
            return;
        }
        if (peerConnectionFactory == null || audioSource == null || localAudioTrack == null) {
            Log.e(TAG, "Cannot start call: WebRTC or audio not initialized");
            runOnUiThread(() -> Toast.makeText(this, "Failed to start call: audio not initialized", Toast.LENGTH_LONG).show());
            endCall();
            return;
        }
        if (participants.size() < 2) {
            Log.e(TAG, "Not enough participants to start call: " + participants.size());
            runOnUiThread(() -> Toast.makeText(this, "Not enough participants", Toast.LENGTH_LONG).show());
            endCall();
            return;
        }
        isCallStarted = true;

        Log.d(TAG, "Starting call for room: " + roomId + ", participants: " + participants.stream().map(u -> u.getId() + ":" + u.getUsername()).collect(Collectors.joining(", ")));

        // Задержка для обеспечения подписки STOMP и загрузки участников
        long delayMs = isInitiator ? 500 : 1000; // 500 мс для инициатора, 1 сек для неинициаторов
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            // Создание PeerConnection для каждого участника
            for (User user : participants) {
                String userId = String.valueOf(user.getId());
                if (!userId.equals(currentUserId) && !peerConnections.containsKey(userId)) {
                    initializePeerConnection(userId, true); // Всегда isOfferer = true
                    Log.d(TAG, "Initialized PeerConnection for user: " + userId);
                }
            }

            // Отправка offer для всех участников
            for (User user : participants) {
                String userId = String.valueOf(user.getId());
                if (!userId.equals(currentUserId)) {
                    PeerConnection pc = peerConnections.get(userId);
                    if (pc != null) {
                        if (pc.iceConnectionState() != PeerConnection.IceConnectionState.CONNECTED &&
                                pc.iceConnectionState() != PeerConnection.IceConnectionState.COMPLETED) {
                            Log.d(TAG, "Creating offer for user: " + userId);
                            createAndSendOffer(userId, pc);
                        } else {
                            Log.d(TAG, "Skipping offer for user: " + userId + ", already connected, iceConnectionState=" + pc.iceConnectionState());
                        }
                    } else {
                        Log.e(TAG, "PeerConnection is null for user: " + userId);
                        runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Connection not initialized for user " + userId, Toast.LENGTH_SHORT).show());
                    }
                }
            }

            // Статистика
            statsHandler = new Handler(Looper.getMainLooper());
            statsRunnable = () -> {
                for (Map.Entry<String, PeerConnection> entry : peerConnections.entrySet()) {
                    String userId = entry.getKey();
                    PeerConnection pc = entry.getValue();
                    if (pc != null) {
                        pc.getStats(statsReport -> {
                            for (RTCStats stats : statsReport.getStatsMap().values()) {
                                if (stats.getType().equals("outbound-rtp") && stats.getId().contains("audio")) {
                                    Log.d(TAG, "Outbound RTP for user " + userId + ": bytesSent=" + stats.getMembers().get("bytesSent"));
                                }
                            }
                        });
                    } else {
                        Log.w(TAG, "No PeerConnection for user " + userId + " during stats collection");
                    }
                }
                statsHandler.postDelayed(statsRunnable, 5000);
            };
            statsHandler.postDelayed(statsRunnable, 5000);
        }, delayMs);
    }

    // Метод для повторной попытки соединений
    private void retryFailedConnections() {
        Log.d(TAG, "Checking connection states for all participants");
        try {
            for (User user : participants) {
                String userId = String.valueOf(user.getId());
                if (!userId.equals(currentUserId)) {
                    PeerConnection peerConnection = peerConnections.get(userId);
                    if (peerConnection != null) {
                        if (
                                peerConnection.iceConnectionState() != PeerConnection.IceConnectionState.CONNECTED &&
                                        peerConnection.iceConnectionState() != PeerConnection.IceConnectionState.COMPLETED ||
                                        peerConnection.connectionState() == PeerConnection.PeerConnectionState.FAILED ||
                                        peerConnection.connectionState() == PeerConnection.PeerConnectionState.CONNECTING ||
                                        peerConnection.connectionState() == PeerConnection.PeerConnectionState.NEW
                        ) {
                            Log.d(TAG, "Retrying connection for user " + userId + ", iceConnectionState: " + peerConnection.iceConnectionState() + ", connectionState: " + peerConnection.connectionState() + ", signalingState: " + peerConnection.signalingState());
                            // Закрываем старое соединение
                            peerConnection.close();
                            peerConnections.remove(userId);
                            signalingStates.remove(userId);
                            sentOffers.remove(userId); // Очищаем sentOffers
                            // Инициализируем новое соединение
                            initializePeerConnection(userId, true); // isOfferer = true
                            PeerConnection newPeerConnection = peerConnections.get(userId);
                            if (newPeerConnection != null) {
                                Log.d(TAG, "Creating retry offer for user " + userId);
                                createAndSendOffer(userId, newPeerConnection);
                            } else {
                                Log.e(TAG, "Failed to initialize PeerConnection for user " + userId + " on retry");
                                runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to reconnect with user " + userId, Toast.LENGTH_SHORT).show());
                            }
                        } else {
                            Log.d(TAG, "Connection with user " + userId + " is already established, iceConnectionState: " + peerConnection.iceConnectionState() + ", connectionState: " + peerConnection.connectionState());
                        }
                    } else {
                        Log.w(TAG, "No PeerConnection for user " + userId + ", initializing new one");
                        initializePeerConnection(userId, true); // isOfferer = true
                        PeerConnection newPeerConnection = peerConnections.get(userId);
                        if (newPeerConnection != null) {
                            Log.d(TAG, "Creating initial offer for user " + userId + " after initializing new connection");
                            createAndSendOffer(userId, newPeerConnection);
                        } else {
                            Log.e(TAG, "Failed to initialize PeerConnection for user " + userId);
                            runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to initialize connection for user " + userId, Toast.LENGTH_SHORT).show());
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error retrying failed connections: " + e.getMessage());
            runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to retry connections", Toast.LENGTH_SHORT).show());
        }
    }

    // [Изменено] Метод initializePeerConnection для добавления отслеживания SignalingState
    /**
     * Доложить свою картинку тем, кто её ещё не получил.
     *
     * Камеру включают один раз, и дорожка в тот миг расходится лишь по
     * тем соединениям, что успели устояться. С остальными — а в разговоре
     * на троих второй собеседник часто подключается позже — она так и не
     * уходила: человек видел картинку у одного и не видел у другого, и
     * помогало только выключить и включить камеру заново, да и то не
     * всегда. Теперь при каждой проверке связи дорожка доходит до всех.
     */
    /** Свой повтор досылки: проверка связи, к которой я цеплялся прежде,
     *  у принявшего разговор не запускается вовсе. */
    private final android.os.Handler досылкаРучка = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable досылкаКруг = new Runnable() {
        @Override public void run() {
            if (isCallEnded) return;
            убратьНеотозвавшихся();
            подтолкнутьЗастрявших();
            досылатьКартинку();
            досылкаРучка.postDelayed(this, 3000);
        }
    };

    /** Сколько кругов собеседник молчит в ответ на наше предложение. */
    private final Map<String, Integer> молчат = new HashMap<>();

    /** Когда позвали каждого: кто не отозвался за минуту, тот не придёт. */
    private final Map<String, Long> позвалиВ = new HashMap<>();

    /**
     * Убрать из разговора тех, кто так и не ответил.
     *
     * Прежде приглашённый висел в списке с надписью «ringing…» до конца
     * разговора, даже если он давно закрыл приложение. В вебе такой
     * звонок сбрасывается через минуту — делаем так же.
     */
    private void убратьНеотозвавшихся() {
        long сейчас = System.currentTimeMillis();
        java.util.List<User> уходят = new java.util.ArrayList<>();
        for (User свой : participants) {
            String номер = String.valueOf(свой.getId());
            if (номер.equals(String.valueOf(currentUserId))) continue;
            if (readyUsers.contains(номер)) { позвалиВ.remove(номер); continue; }
            Long позвали = позвалиВ.get(номер);
            if (позвали == null) { позвалиВ.put(номер, сейчас); continue; }
            if (сейчас - позвали > 60000) уходят.add(свой);
        }
        for (User ушедший : уходят) {
            String номер = String.valueOf(ушедший.getId());
            Log.d(TAG, "Собеседник " + номер + " не ответил за минуту — убираем из разговора");
            позвалиВ.remove(номер);
            int место = getParticipantPosition(номер);
            participants.remove(ушедший);
            PeerConnection pc = peerConnections.remove(номер);
            if (pc != null) { pc.close(); pc.dispose(); }
            runOnUiThread(() -> {
                if (место >= 0) {
                    participantsAdapter.notifyItemRemoved(место);
                    videoParticipantsAdapter.notifyItemRemoved(место);
                }
                refreshParticipants();
                updateHeader();
                Toast.makeText(GroupCallActivity.this,
                        ушедший.getUsername() + " did not answer", Toast.LENGTH_SHORT).show();
            });
            if (осталосьСобеседников(номер) == 0) {
                Log.d(TAG, "Никто не ответил — кладём трубку");
                runOnUiThread(this::endCall);
            }
        }
    }

    /**
     * Повторить предложение тому, кто не ответил.
     *
     * Соединение, пославшее предложение, ждёт ответа и до него ничего
     * другого не принимает. Если ответ потерялся — а он теряется, —
     * соединение остаётся в этом ожидании навсегда: камеру уже не
     * включить, потому что новую дорожку добавляют только в спокойное
     * соединение. Повтор того же предложения выводит из этого тупика.
     */
    private void подтолкнутьЗастрявших() {
        for (Map.Entry<String, PeerConnection> запись : peerConnections.entrySet()) {
            String userId = запись.getKey();
            PeerConnection pc = запись.getValue();
            if (pc == null) continue;
            if (pc.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                int кругов = молчат.containsKey(userId) ? молчат.get(userId) + 1 : 1;
                молчат.put(userId, кругов);
                if (кругов >= 2 && кругов % 2 == 0) {
                    /*
                     * Составляем предложение заново, а не шлём прежнее.
                     * Слово в слово то же самое собеседник отбрасывает
                     * как уже виденное — и помощи от повтора нет.
                     */
                    Log.d(TAG, "Собеседник " + userId + " молчит " + (кругов * 3) + " с — предлагаем заново");
                    pc.createOffer(new SdpObserver() {
                        @Override public void onCreateSuccess(SessionDescription sdp) {
                            pc.setLocalDescription(new SdpObserver() {
                                @Override public void onSetSuccess() {
                                    sendSignal(createSignalJson("offer", sdp, userId));
                                    Log.d(TAG, "Новое предложение ушло к " + userId);
                                }
                                @Override public void onSetFailure(String s) { Log.e(TAG, "Повтор, setLocal: " + s); }
                                @Override public void onCreateSuccess(SessionDescription s) { }
                                @Override public void onCreateFailure(String s) { }
                            }, sdp);
                        }
                        @Override public void onCreateFailure(String s) { Log.e(TAG, "Повтор, createOffer: " + s); }
                        @Override public void onSetSuccess() { }
                        @Override public void onSetFailure(String s) { }
                    }, new MediaConstraints());
                }
            } else {
                молчат.remove(userId);
            }
        }
    }

    /**
     * Замок на камеру.
     *
     * Досылка ходит по главному потоку, а включают и выключают камеру в
     * стороне от него. Между «дорожка ещё не пуста» и «дорожку уже
     * отпустили» помещается целый круг досылки — она хваталась за
     * освобождённую память, и приложение падало. Под замком этой щели
     * нет.
     */
    private final Object замокКамеры = new Object();

    private void досылатьКартинку() {
        synchronized (замокКамеры) {
        if (!isCameraOn || localVideoTrack == null) return;
        for (Map.Entry<String, PeerConnection> entry : peerConnections.entrySet()) {
            String userId = entry.getKey();
            PeerConnection pc = entry.getValue();
            if (pc == null) continue;
            RtpSender место = videoTrackSenders.get(userId);
            if (место != null) {
                // Место уже есть — кладём в него нынешнюю дорожку
                try { место.setTrack(localVideoTrack, false); continue; } catch (Exception e) {
                    Log.w(TAG, "Место у " + userId + " не приняло камеру: " + e.getMessage());
                    videoTrackSenders.remove(userId);
                }
            }
            if (pc.signalingState() != PeerConnection.SignalingState.STABLE) continue;
            try {
                RtpSender sender = pc.addTrack(localVideoTrack, Arrays.asList("stream0"));
                videoTrackSenders.put(userId, sender);
                Log.d(TAG, "Досылаем картинку собеседнику " + userId);
                pc.createOffer(new SdpObserver() {
                    @Override public void onCreateSuccess(SessionDescription sdp) {
                        pc.setLocalDescription(new SdpObserver() {
                            @Override public void onSetSuccess() {
                                sendSignal(createSignalJson("offer", sdp, userId));
                                sendSignal(createSignalJson("cameraOn", null, userId));
                                Log.d(TAG, "Досланное предложение ушло к " + userId);
                            }
                            @Override public void onSetFailure(String s) { Log.e(TAG, "Досылка, setLocal: " + s); }
                            @Override public void onCreateSuccess(SessionDescription s) { }
                            @Override public void onCreateFailure(String s) { }
                        }, sdp);
                    }
                    @Override public void onCreateFailure(String s) { Log.e(TAG, "Досылка, createOffer: " + s); }
                    @Override public void onSetSuccess() { }
                    @Override public void onSetFailure(String s) { }
                }, new MediaConstraints());
            } catch (Exception e) {
                Log.e(TAG, "Картинку доложить не вышло для " + userId + ": " + e.getMessage());
            }
        }
        }
    }

    private void initializePeerConnection(String userId, boolean isOfferer) {
        if (localAudioTrack == null) {
            Log.e(TAG, "localAudioTrack is null, cannot initialize PeerConnection for user " + userId);
            runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Audio track not initialized for user " + userId, Toast.LENGTH_SHORT).show());
            return;
        }

        // Создаем MediaStream и добавляем аудиотрек
        MediaStream mediaStream = peerConnectionFactory.createLocalMediaStream("stream0");
        if (mediaStream == null) {
            Log.e(TAG, "Failed to create MediaStream for user " + userId);
            runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to create media stream for user " + userId, Toast.LENGTH_SHORT).show());
            return;
        }
        mediaStream.addTrack(localAudioTrack);
        Log.d(TAG, "Added local audio track to MediaStream for user " + userId);

        // Настраиваем конфигурацию для PeerConnection
        PeerConnection.RTCConfiguration config = new PeerConnection.RTCConfiguration(Arrays.asList(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("turn:16.170.203.109:3478?transport=tcp")
                        .setUsername(isOfferer ? "username1" : "username2")
                        .setPassword(isOfferer ? "key1" : "key2")
                        .createIceServer()
        ));
        config.iceTransportsType = PeerConnection.IceTransportsType.ALL;
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;

        // Создаем PeerConnection
        PeerConnection peerConnection = peerConnectionFactory.createPeerConnection(config, new PeerConnection.Observer() {
            @Override
            public void onSignalingChange(PeerConnection.SignalingState newState) {
                Log.d(TAG, "SignalingState for user " + userId + ": " + newState);
                signalingStates.put(userId, newState);
            }

            @Override
            public void onIceCandidate(IceCandidate candidate) {
                Log.d(TAG, "ICE candidate for user " + userId + ": " + candidate);
                sendSignal(createSignalJson("candidate", candidate, userId));
            }

            @Override
            public void onIceCandidatesRemoved(IceCandidate[] candidates) {
                Log.d(TAG, "ICE candidates removed for user " + userId + ": " + Arrays.toString(candidates));
            }

            @Override
            public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {
                Log.d(TAG, "IceConnectionState for user " + userId + ": " + newState);
                if (newState == PeerConnection.IceConnectionState.FAILED || newState == PeerConnection.IceConnectionState.DISCONNECTED) {
                    Log.w(TAG, "ICE connection failed for user " + userId);
                    runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Connection failed for user " + userId, Toast.LENGTH_SHORT).show());
                } else if (newState == PeerConnection.IceConnectionState.CONNECTED) {
                    Log.d(TAG, "ICE connection established for user " + userId);
                    readyUsers.add(userId); // [ДОБАВЛЕНО]: Добавляем пользователя в readyUsers
                    runOnUiThread(GroupCallActivity.this::смолкнуть);
                    refreshParticipants();
                    // Прежде здесь всплывало «Connected to user 2» прямо поверх
                    // кнопок, да ещё и с голым номером. В строке участника и
                    // так написано «in the call» — этого довольно.
                }
            }

            @Override
            public void onIceConnectionReceivingChange(boolean receiving) {
                Log.d(TAG, "onIceConnectionReceivingChange for user " + userId + ": " + receiving);
            }

            @Override
            public void onConnectionChange(PeerConnection.PeerConnectionState newState) {
                Log.d(TAG, "onConnectionChange for user " + userId + ": " + newState);
            }

            @Override
            public void onDataChannel(DataChannel dataChannel) {
                Log.d(TAG, "onDataChannel for user " + userId);
            }

            @Override
            public void onRenegotiationNeeded() {
                Log.d(TAG, "onRenegotiationNeeded for user " + userId);
            }

            @Override
            public void onAddStream(MediaStream stream) {
                Log.d(TAG, "onAddStream for user " + userId);
            }

            @Override
            public void onRemoveStream(MediaStream stream) {
                Log.d(TAG, "onRemoveStream for user " + userId);
            }

            @Override
            public void onAddTrack(RtpReceiver receiver, MediaStream[] mediaStreams) {
                if (mediaStreams.length > 0) {
                    // ВНИМАНИЕ: здесь раньше стояло String userId = receiver.id();
                    // Это затеняло параметр userId метода initializePeerConnection.
                    // receiver.id() возвращает не идентификатор участника, а id самого
                    // приёмника (вида "video_1788798583428"), поэтому удалённая
                    // видеодорожка клалась в remoteVideoTracks под чужим ключом,
                    // а getVideoView() по нему не находил SurfaceViewRenderer.
                    // Обработчик cameraOn искал дорожку по настоящему userId и,
                    // разумеется, не находил — видео собеседника не появлялось никогда.
                    Log.d(TAG, "onAddTrack for user " + userId + ", receiver id: " + receiver.id());
                    if (!mediaStreams[0].audioTracks.isEmpty()) {
                        AudioTrack remoteAudioTrack = mediaStreams[0].audioTracks.get(0);
                        remoteAudioTrack.setEnabled(true);
                        Log.d(TAG, "Remote audio track added for user " + userId);
                    }
                    if (!mediaStreams[0].videoTracks.isEmpty()) {
                        VideoTrack remoteVideoTrack = mediaStreams[0].videoTracks.get(0);
                        remoteVideoTrack.setEnabled(true);
                        remoteVideoTracks.put(userId, remoteVideoTrack);
                        runOnUiThread(() -> {
                            SurfaceViewRenderer videoView = videoParticipantsAdapter.getVideoView(userId);
                            if (videoView != null) {
                                // Очистка и повторная инициализация
                                videoView.release();
                                videoView.init(remoteEglBase.getEglBaseContext(), new RendererCommon.RendererEvents() {
                                    @Override
                                    public void onFirstFrameRendered() {
                                        Log.d(TAG, "First frame rendered for user " + userId);
                                    }
                                    @Override
                                    public void onFrameResolutionChanged(int videoWidth, int videoHeight, int rotation) {
                                        Log.d(TAG, "Frame resolution changed for user " + userId + ": " + videoWidth + "x" + videoHeight);
                                    }
                                });
                                videoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
                                /* Аппаратный растягиватель выключен: он ужимает буфер
                                   поверхности до размера кадра и растягивает его
                                   компоновщиком — вписывание в плитку тогда не
                                   соблюдается, и широкий экран с компьютера приходил
                                   обрезанным по бокам. */
                                videoView.setEnableHardwareScaler(false);
                                videoView.setZOrderMediaOverlay(true);
                                videoView.setVisibility(View.VISIBLE);
                                remoteVideoTrack.addSink(videoView);
                                videoParticipantsAdapter.setVideoViewInitialized(userId, true);
                                videoParticipantsAdapter.setVideoTrackBound(userId, true);
                                videoParticipantsAdapter.setCameraState(userId, true);
                                videoParticipantsAdapter.setVideoTrack(userId, remoteVideoTrack);
                                Log.d(TAG, "Bound video track to SurfaceViewRenderer for user " + userId);
                            } else {
                                Log.w(TAG, "SurfaceViewRenderer is null for user " + userId);
                                videoParticipantsAdapter.setCameraState(userId, true);
                            }
                        });
                        Log.d(TAG, "Remote video track added for user " + userId);
                    }
                }
            }

            @Override
            public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {
                Log.d(TAG, "onIceGatheringChange for user " + userId + ": " + newState);
            }
        });

        // Проверяем успешность создания PeerConnection
        if (peerConnection == null) {
            Log.e(TAG, "Failed to initialize PeerConnection for user " + userId);
            runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to initialize connection for user " + userId, Toast.LENGTH_SHORT).show());
            return;
        }

        // Добавляем аудиотрек
        peerConnection.addTrack(localAudioTrack, Arrays.asList("stream0"));
        Log.d(TAG, "Added local audio track to PeerConnection for user " + userId);

        /* Вошедшему посреди разговора сразу даём то, что мы показываем:
           идёт показ экрана — отдаём экран, иначе камеру. Прежде
           отдавали только камеру, и пришедший во время показа не видел
           его вовсе. */
        if (isScreenOn && screenTrack != null) {
            try {
                videoTrackSenders.put(userId, peerConnection.addTrack(screenTrack, Arrays.asList("stream0")));
                sendSignal(createSignalJson("screenOn", null, userId));
                Log.d(TAG, "Вошедшему " + userId + " сразу отдали экран");
            } catch (Exception e) {
                Log.e(TAG, "Не вышло отдать экран " + userId + ": " + e.getMessage());
            }
        } else if (isCameraOn && localVideoTrack != null && isVideoTrackReady.get()) {
            try {
                videoTrackSenders.put(userId, peerConnection.addTrack(localVideoTrack, Arrays.asList("stream0")));
                Log.d(TAG, "Added local video track to PeerConnection for user " + userId);
            } catch (Exception e) {
                Log.e(TAG, "Failed to add video track for user " + userId + ": " + e.getMessage());
                runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to add video track for user " + userId, Toast.LENGTH_SHORT).show());
            }
        } else {
            Log.d(TAG, "Video track not added for user " + userId + ": isCameraOn=" + isCameraOn + ", localVideoTrack=" + (localVideoTrack != null) + ", isVideoTrackReady=" + isVideoTrackReady.get());
        }

        // Сохраняем PeerConnection и обновляем состояние сигнализации
        peerConnections.put(userId, peerConnection);
        signalingStates.put(userId, PeerConnection.SignalingState.STABLE);
        Log.d(TAG, "PeerConnection initialized for user " + userId);
        if (isOfferer) {
            Log.d(TAG, "Creating and sending offer for user " + userId + " as offerer");
            createAndSendOffer(userId, peerConnection);
        }
    }

    private void createAndSendOffer(String userId, PeerConnection peerConnection) {
        if (peerConnection == null) {
            Log.e(TAG, "Cannot create offer, PeerConnection is null for user " + userId);
            runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Connection not initialized for user " + userId, Toast.LENGTH_SHORT).show());
            return;
        }
        // Проверяем, установлено ли соединение
        if (peerConnection.iceConnectionState() == PeerConnection.IceConnectionState.CONNECTED &&
                peerConnection.signalingState() == PeerConnection.SignalingState.STABLE) {
            Log.d(TAG, "Connection with user " + userId + " is already established, skipping offer creation");
            return;
        }
        if (sentOffers.contains(userId)) {
            Log.d(TAG, "Offer already sent to user " + userId + ", skipping");
            return;
        }
        peerConnection.createOffer(new SdpObserver() {
            @Override
            public void onCreateSuccess(SessionDescription sdp) {
                peerConnection.setLocalDescription(new SdpObserver() {
                    @Override
                    public void onSetSuccess() {
                        Log.d(TAG, "Set local description for offer to user " + userId);
                        sendSignal(createSignalJson("offer", sdp, userId));
                        sentOffers.add(userId); // Отмечаем, что offer отправлен
                        Log.d(TAG, "Sent offer to user " + userId);
                    }
                    @Override
                    public void onSetFailure(String error) {
                        Log.e(TAG, "Failed to set local description for offer to user " + userId + ": " + error);
                        runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to send offer to user " + userId, Toast.LENGTH_SHORT).show());
                    }
                    @Override
                    public void onCreateSuccess(SessionDescription sdp) {}
                    @Override
                    public void onCreateFailure(String error) {}
                }, sdp);
            }
            @Override
            public void onCreateFailure(String error) {
                Log.e(TAG, "Failed to create offer for user " + userId + ": " + error);
                runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to create offer for user " + userId, Toast.LENGTH_SHORT).show());
            }
            @Override
            public void onSetSuccess() {}
            @Override
            public void onSetFailure(String error) {}
        }, new MediaConstraints());
    }

    private void handleSignal(JSONObject signalMessage) {
        try {
            String from = signalMessage.getString("from");
            if (from.equals(currentUserId)) {
                Log.d(TAG, "Ignoring signal from self: " + signalMessage.toString());
                return;
            }
            String to = signalMessage.optString("to", null);
            if (to != null && !to.equals(currentUserId)) {
                Log.d(TAG, "Ignoring signal not addressed to current user: " + signalMessage.toString());
                return;
            }

            JSONObject signal = signalMessage.getJSONObject("signal");
            String type = signal.getString("type");
            String fromId = from;
            Log.d(TAG, "Processing signal from: " + fromId + ", type: " + type + ", payload: " + signalMessage.toString());

            switch (type) {
                case "groupCallInvite":
                    if (!isInitiator) {
                        String receivedRoomId = signal.getString("roomId");
                        String initiatorName = signal.getString("initiatorName");
                        roomId = receivedRoomId;
                        currentRoomId = roomId;
                        Toast.makeText(this, initiatorName + " invites you to a group call", Toast.LENGTH_LONG).show();
                        sendSignal(createSignalJson("acceptCall", null, from));
                        sendReadySignal();
                    }
                    break;

                case "acceptCall":
                    if (isInitiator) {
                        String userName = participants.stream()
                                .filter(u -> String.valueOf(u.getId()).equals(fromId))
                                .findFirst()
                                .map(User::getUsername)
                                .orElse("User " + fromId);
                        Toast.makeText(this, userName + " accepted the group call", Toast.LENGTH_LONG).show();
                        Log.d(TAG, "User " + userName + " accepted call, readyUsers: " + readyUsers.size() + ", expected: " + (participants.size() - 1));
                    } else {
                        // Для неинициатора: создаём PeerConnection для нового участника
                        if (!peerConnections.containsKey(fromId)) {
                            Log.d(TAG, "Non-initiator initializing PeerConnection for new user " + fromId);
                            initializePeerConnection(fromId, true); // isOfferer = true
                            PeerConnection pc = peerConnections.get(fromId);
                            if (pc != null) {
                                createAndSendOffer(fromId, pc);
                            } else {
                                Log.e(TAG, "PeerConnection is null for user " + fromId);
                                runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to initialize connection for user " + fromId, Toast.LENGTH_SHORT).show());
                            }
                        }
                    }
                    break;

                case "ready":
                    if (isInitiator) {
                        readyUsers.add(fromId);
                        refreshParticipants();
                        // Человек подключился позже — расскажем ему, выключен ли
                        // у нас микрофон, иначе он увидит нас обычными
                        if (micMuted) sendSignal(createSignalJson("micOff", null, fromId));
                        String userName = participants.stream()
                                .filter(u -> String.valueOf(u.getId()).equals(fromId))
                                .findFirst()
                                .map(User::getUsername)
                                .orElse("User " + fromId);
                        Log.d(TAG, "User " + userName + " is ready, readyUsers size: " + readyUsers.size() + ", expected: " + (participants.size() - 1));
                        смолкнуть();
                        if (readyUsers.size() == participants.size() - 1) {
                            isWaiting = false;
                            Log.d(TAG, "All participants ready, starting call");
                            checkPermissionsAndStartCall();
                        } else {
                            Log.d(TAG, "Waiting for more ready signals, current: " + readyUsers.size() + ", needed: " + (participants.size() - 1));
                        }
                    } else {
                        // Для неинициатора: создаём PeerConnection и отправляем offer всем участникам
                        Log.d(TAG, "Non-initiator received ready from " + fromId + ", initializing connections to all participants");
                        for (User user : participants) {
                            String userId = String.valueOf(user.getId());
                            if (!userId.equals(currentUserId) && !peerConnections.containsKey(userId)) {
                                Log.d(TAG, "Non-initiator initializing PeerConnection for user " + userId);
                                initializePeerConnection(userId, true); // isOfferer = true
                                PeerConnection pc = peerConnections.get(userId);
                                if (pc != null) {
                                    createAndSendOffer(userId, pc);
                                } else {
                                    Log.e(TAG, "PeerConnection is null for user " + userId);
                                    runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to initialize connection for user " + userId, Toast.LENGTH_SHORT).show());
                                }
                            }
                        }
                    }
                    break;

                case "rejectCall":
                    if (isInitiator) {
                        String userName = participants.stream()
                                .filter(u -> String.valueOf(u.getId()).equals(fromId))
                                .findFirst()
                                .map(User::getUsername)
                                .orElse("User " + fromId);
                        Toast.makeText(this, userName + " rejected the group call", Toast.LENGTH_LONG).show();
                        participants.removeIf(u -> String.valueOf(u.getId()).equals(fromId));
                        refreshParticipants();
                        refreshParticipants();
                        if (осталосьСобеседников(fromId) == 0) {
                            saveCall("rejected");
                            endCall();
                        }
                    }
                    break;

                case "offer":
                    Log.d(TAG, "Processing signal from: " + fromId + ", type: offer, payload: " + signalMessage.toString());
                    // Подпись собеседника: не сошлась — отключаем его одного,
                    // остальные в звонке продолжают говорить
                    if (verifyFrom(fromId, signal.optString("sdp", null),
                            signal.optString("signature", null),
                            signal.optString("deviceId", null))) {
                        break;
                    }
                    if (true) {
                        // Существующее PeerConnection НЕ пересоздаём. Раньше здесь стоял
                        // existingPc.close(), и при одновременных офферах (а в mesh-звонке
                        // офферы шлют обе стороны) каждый участник уничтожал ровно то
                        // соединение, к которому относился уже летящий к нему answer.
                        // Коллизию офферов разрешаем ниже по правилу polite/impolite —
                        // так же, как это делает веб-клиент.
                        if (!peerConnections.containsKey(fromId)) {
                            initializePeerConnection(fromId, false);
                        }
                        final PeerConnection pc = peerConnections.get(fromId);
                        if (pc == null) {
                            Log.e(TAG, "PeerConnection is null for user " + fromId);
                            runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to initialize connection for user " + fromId, Toast.LENGTH_SHORT).show());
                            return;
                        }
                        String sdp = signal.getString("sdp");
                        if (isCameraOn && !isVideoTrackReady.get()) {
                            Log.w(TAG, "Video track not ready, postponing offer processing for user " + fromId);
                            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                                if (isVideoTrackReady.get()) {
                                    Log.d(TAG, "Video track ready, processing postponed offer for user " + fromId);
                                    processOffer(pc, fromId, sdp);
                                } else {
                                    Log.w(TAG, "Video track still not ready, proceeding with audio-only for user " + fromId);
                                    processOffer(pc, fromId, sdp);
                                }
                            }, 2000);
                            return;
                        }
                        // Проверяем состояние сигнализации у самого PeerConnection,
                        // а не по кэшу в signalingStates — кэш отстаёт от реального состояния.
                        PeerConnection.SignalingState currentState = pc.signalingState();
                        signalingStates.put(fromId, currentState);

                        // Разрешение коллизии офферов. Правило то же, что в веб-клиенте:
                        // вежлив тот, у кого userId больше. Невежливый игнорирует чужой
                        // offer и ждёт answer на свой, вежливый откатывает свой offer
                        // и отвечает на чужой. Без этого две стороны отвечают друг другу
                        // одновременно и соединение не устанавливается никогда.
                        if (currentState == PeerConnection.SignalingState.HAVE_LOCAL_OFFER
                                && !isPoliteTowards(fromId)) {
                            Log.d(TAG, "Impolite peer ignoring simultaneous offer from " + fromId);
                            break;
                        }

                        if (currentState != PeerConnection.SignalingState.STABLE) {
                            Log.d(TAG, "Rolling back signaling state for user " + fromId + " from state " + currentState);
                            pc.setLocalDescription(new SdpObserver() {
                                @Override
                                public void onSetSuccess() {
                                    Log.d(TAG, "Rollback successful for user " + fromId);
                                    signalingStates.put(fromId, PeerConnection.SignalingState.STABLE);
                                    processOffer(pc, fromId, sdp);
                                }
                                @Override
                                public void onSetFailure(String error) {
                                    Log.e(TAG, "Rollback failed for user " + fromId + ": " + error);
                                    runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to rollback state for user " + fromId, Toast.LENGTH_SHORT).show());
                                    // Создаём новое PeerConnection после неудачного отката
                                    Log.w(TAG, "Creating new PeerConnection after rollback failure for user " + fromId);
                                    peerConnections.remove(fromId);
                                    signalingStates.remove(fromId);
                                    sentOffers.remove(fromId);
                                    initializePeerConnection(fromId, false);
                                    PeerConnection newPc = peerConnections.get(fromId);
                                    if (newPc != null) {
                                        processOffer(newPc, fromId, sdp);
                                    } else {
                                        Log.e(TAG, "Failed to create new PeerConnection for user " + fromId);
                                        runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to initialize connection for user " + fromId, Toast.LENGTH_SHORT).show());
                                    }
                                }
                                @Override
                                public void onCreateSuccess(SessionDescription sdp) {}
                                @Override
                                public void onCreateFailure(String error) {}
                            }, new SessionDescription(SessionDescription.Type.ROLLBACK, ""));
                        } else {
                            processOffer(pc, fromId, sdp);
                        }
                    }
                    break;

                case "answer":
                    if (verifyFrom(fromId, signal.optString("sdp", null),
                            signal.optString("signature", null),
                            signal.optString("deviceId", null))) {
                        break;
                    }
                    final PeerConnection peerConn = peerConnections.get(fromId); // Переименовано с pc на peerConn
                    if (peerConn != null) {
                        String sdp = signal.getString("sdp");
                        peerConn.setRemoteDescription(new SdpObserver() {
                            @Override
                            public void onSetSuccess() {
                                Log.d(TAG, "Remote answer set for user " + fromId);
                                signalingStates.put(fromId, PeerConnection.SignalingState.STABLE);
                                // [НОВОЕ] Принудительная ренеготиация для всех других PC, если камера включена
                                if (isCameraOn && localVideoTrack != null && isVideoTrackReady.get()) {
                                    for (Map.Entry<String, PeerConnection> entry : peerConnections.entrySet()) {
                                        String otherUserId = entry.getKey();
                                        PeerConnection otherPc = entry.getValue();
                                        // Пропускаем fromId (уже обработан) и текущего пользователя
                                        if (!otherUserId.equals(fromId) && !otherUserId.equals(currentUserId) && otherPc != null && otherPc.signalingState() == PeerConnection.SignalingState.STABLE) {
                                            // Проверяем, добавлен ли видеотрек ранее
                                            RtpSender existingSender = videoTrackSenders.get(otherUserId);
                                            if (existingSender == null) {
                                                RtpSender sender = otherPc.addTrack(localVideoTrack, Arrays.asList("stream0"));
                                                videoTrackSenders.put(otherUserId, sender);
                                                Log.d(TAG, "Forced add video track to PC for userId=" + otherUserId + " after answer from " + fromId);
                                            } else {
                                                Log.d(TAG, "Video track already added for userId=" + otherUserId);
                                            }
                                            otherPc.createOffer(new SdpObserver() {
                                                @Override
                                                public void onCreateSuccess(SessionDescription sdp) {
                                                    otherPc.setLocalDescription(new SdpObserver() {
                                                        @Override
                                                        public void onSetSuccess() {
                                                            sendSignal(createSignalJson("offer", sdp, otherUserId));
                                                            Log.d(TAG, "Forced renegotiated offer sent to userId=" + otherUserId + " after answer from " + fromId);
                                                        }
                                                        @Override
                                                        public void onSetFailure(String error) {
                                                            Log.e(TAG, "Failed to set forced renegotiated offer for userId=" + otherUserId + ": " + error);
                                                        }
                                                        @Override
                                                        public void onCreateSuccess(SessionDescription sdp) {}
                                                        @Override
                                                        public void onCreateFailure(String error) {}
                                                    }, sdp);
                                                }
                                                @Override
                                                public void onCreateFailure(String error) {
                                                    Log.e(TAG, "Failed to create forced renegotiated offer for userId=" + otherUserId + ": " + error);
                                                }
                                                @Override
                                                public void onSetSuccess() {}
                                                @Override
                                                public void onSetFailure(String error) {}
                                            }, new MediaConstraints());
                                        } else {
                                            Log.d(TAG, "Skipped renegotiation for userId=" + otherUserId + ": not STABLE, null, or self");
                                        }
                                    }
                                }
                            }
                            @Override
                            public void onSetFailure(String error) {
                                Log.e(TAG, "Failed to set remote answer for user " + fromId + ": " + error);
                                runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to process answer from user " + fromId, Toast.LENGTH_SHORT).show());
                            }
                            @Override
                            public void onCreateSuccess(SessionDescription sdp) {}
                            @Override
                            public void onCreateFailure(String error) {}
                        }, new SessionDescription(SessionDescription.Type.ANSWER, sdp));
                    }
                    break;

                case "candidate":
                    JSONObject iceCandidate = signal.getJSONObject("iceCandidate");
                    String candidate = iceCandidate.getString("candidate");
                    String sdpMid = iceCandidate.getString("sdpMid");
                    int sdpMLineIndex = iceCandidate.getInt("sdpMLineIndex");
                    IceCandidate iceCandidateToAdd = new IceCandidate(sdpMid, sdpMLineIndex, candidate);
                    final PeerConnection pc = peerConnections.get(fromId);
                    if (pc != null) {
                        pc.addIceCandidate(iceCandidateToAdd);
                        Log.d(TAG, "ICE candidate added for user " + fromId);
                    }
                    break;

                case "endCall":
                    String userName = participants.stream()
                            .filter(u -> String.valueOf(u.getId()).equals(fromId))
                            .findFirst()
                            .map(User::getUsername)
                            .orElse("User " + fromId);
                    Toast.makeText(this, userName + " left the group call", Toast.LENGTH_LONG).show();
                    int position = -1;
                    for (int i = 0; i < participants.size(); i++) {
                        if (String.valueOf(participants.get(i).getId()).equals(fromId)) {
                            position = i;
                            break;
                        }
                    }
                    if (position != -1) {
                        participants.remove(position);
                        refreshParticipants();
                        participantsAdapter.notifyItemRemoved(position);
                        videoParticipantsAdapter.notifyItemRemoved(position);
                    }
                    PeerConnection peerConnection = peerConnections.remove(fromId);
                    if (peerConnection != null) {
                        peerConnection.close();
                        peerConnection.dispose();
                    }
                    if (осталосьСобеседников(fromId) == 0) {
                        Log.d(TAG, "Собеседников не осталось — кладём трубку");
                        endCall();
                    } else {
                        Log.d(TAG, "Разговор продолжается, осталось: " + осталосьСобеседников(fromId));
                    }
                    break;

                case "micOff":
                case "micOn":
                    boolean muted = "micOff".equals(type);
                    Log.d(TAG, "User " + fromId + (muted ? " muted" : " unmuted") + " their microphone");
                    runOnUiThread(() -> {
                        if (muted) mutedUsers.add(fromId);
                        else mutedUsers.remove(fromId);
                        refreshParticipants();
                    });
                    break;

                /* Чужой показ экрана для нас ничем не отличается от
                   включённой камеры: та же дорожка в том же месте,
                   только кадр пошире. Разбираем теми же руками. */
                case "joined": {
                    /* Кого-то позвали в разговор уже на ходу. */
                    String кто = signal.optString("peers", "").trim();
                    if (кто.isEmpty() || кто.equals(currentUserId)) break;
                    boolean уже = false;
                    for (User свой : participants) {
                        if (String.valueOf(свой.getId()).equals(кто)) { уже = true; break; }
                    }
                    if (!уже) {
                        Log.d(TAG, "В разговор вошёл " + кто);
                        ArrayList<String> один = new ArrayList<>();
                        один.add(кто);
                        runOnUiThread(() -> loadParticipants(один));
                    }
                    break;
                }

                case "screenOn":
                case "cameraOn":
                    Log.d(TAG, "User " + fromId + " turned on their camera");
                    runOnUiThread(() -> {
                        cameraStates.put(fromId, true);
                        videoParticipantsAdapter.setCameraState(fromId, true);
                        SurfaceViewRenderer videoView = videoParticipantsAdapter.getVideoView(fromId);
                        if (videoView != null) {
                            /*
                             * Отвязываем окно от дорожки прежде, чем рушить.
                             * Иначе дорожка продолжает слать кадры в снесённое
                             * окно, а новое остаётся пустым — на экране висит
                             * один кадр, пойманный в миг перестройки.
                             */
                            VideoTrack прежняя = remoteVideoTracks.get(fromId);
                            if (прежняя != null) {
                                try { прежняя.removeSink(videoView); } catch (Exception e) {
                                    Log.w(TAG, "Окно уже отвязано от дорожки: " + e.getMessage());
                                }
                            }
                            videoView.release();
                            videoView.init(remoteEglBase.getEglBaseContext(), new RendererCommon.RendererEvents() {
                                @Override
                                public void onFirstFrameRendered() {
                                    Log.d(TAG, "First frame rendered for user " + fromId);
                                }
                                @Override
                                public void onFrameResolutionChanged(int videoWidth, int videoHeight, int rotation) {
                                    Log.d(TAG, "Frame resolution changed for user " + fromId + ": " + videoWidth + "x" + videoHeight);
                                }
                            });
                            videoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
                            videoView.setEnableHardwareScaler(false); // см. пояснение выше
                            videoView.setZOrderMediaOverlay(true);
                            videoView.setVisibility(View.VISIBLE);
                            VideoTrack videoTrack = remoteVideoTracks.get(fromId);
                            if (videoTrack != null) {
                                videoTrack.addSink(videoView);
                                videoParticipantsAdapter.setVideoTrackBound(fromId, true);
                                videoParticipantsAdapter.setVideoTrack(fromId, videoTrack);
                                Log.d(TAG, "Bound video track to SurfaceViewRenderer for user " + fromId);
                            } else {
                                Log.w(TAG, "No video track available for user " + fromId + " yet, waiting for onAddTrack");
                            }
                        } else {
                            Log.w(TAG, "No SurfaceViewRenderer available for user " + fromId);
                        }
                        /*
                         * Показываем плитки сами.
                         *
                         * Прежде экран переключался на них, только когда
                         * включаешь свою камеру. Собеседник включал свою —
                         * и телефон продолжал показывать список имён, а
                         * картинку было не увидеть вовсе.
                         */
                        if (!isVideoMode) {
                            Log.d(TAG, "Собеседник показал картинку — переходим к плиткам");
                            toggleMode();
                        }
                    });
                    break;

                case "screenOff":
                case "cameraOff":
                    Log.d(TAG, "User " + fromId + " turned off their camera");
                    runOnUiThread(() -> {
                        cameraStates.put(fromId, false);
                        videoParticipantsAdapter.setCameraState(fromId, false);
                        /*
                         * Дорожку оставляем в памяти: собеседник включит
                         * камеру снова, ничего не предлагая заново, — и
                         * привязывать будет нечего, если мы её забудем.
                         */
                        VideoTrack videoTrack = remoteVideoTracks.get(fromId);
                        if (videoTrack != null) {
                            // dispose() здесь вызывать НЕЛЬЗЯ: удалённая дорожка
                            // принадлежит PeerConnection, а не нам. Освобождение
                            // её нативного объекта роняло весь процесс по SIGABRT
                            // в signaling-потоке libjingle через секунду после
                            // прихода cameraOff. Достаточно отцепить рендерер —
                            // дорожку освободит сам PeerConnection при закрытии.
                            SurfaceViewRenderer videoView = videoParticipantsAdapter.getVideoView(fromId);
                            if (videoView != null) {
                                try {
                                    videoTrack.removeSink(videoView);
                                } catch (Exception e) {
                                    Log.w(TAG, "Не удалось отцепить рендерер для " + fromId + ": " + e.getMessage());
                                }
                            }
                        }
                        Toast.makeText(GroupCallActivity.this, participants.stream()
                                .filter(u -> String.valueOf(u.getId()).equals(fromId))
                                .findFirst()
                                .map(User::getUsername)
                                .orElse("User " + fromId) + " stopped their video", Toast.LENGTH_SHORT).show();
                    });
                    break;
            }
        } catch (JSONException e) {
            Log.e(TAG, "Error parsing signal message: " + e.getMessage());
        }
    }

    // [Добавлено] Метод для обработки offer после проверки состояния
    /**
     * Кто из двух участников «вежливый» при одновременных офферах.
     * Правило должно совпадать с веб-клиентом (GroupCallActivity.js):
     * вежлив тот, чей userId больше.
     */
    private boolean isPoliteTowards(String otherUserId) {
        try {
            return Long.parseLong(currentUserId) > Long.parseLong(otherUserId);
        } catch (NumberFormatException e) {
            Log.w(TAG, "Нечисловые userId (" + currentUserId + ", " + otherUserId + "), сравниваем как строки");
            return currentUserId.compareTo(otherUserId) > 0;
        }
    }

    private void processOffer(PeerConnection pc, String fromId, String sdp) {
        processOffer(pc, fromId, sdp, true);
    }

    /* Связь рвётся, собеседник пересобирает её у себя и присылает
       предложение, которое к нашей старой связи уже не подходит —
       WebRTC отвечает «порядок m-линий не совпадает». Раньше на этом
       всё и замирало: звонок идёт, а картинки и звука от человека нет
       до конца разговора. Теперь в таком случае пересобираем связь с
       ним заново и принимаем предложение уже ею. Один раз, чтобы не
       ходить по кругу. */
    private void processOffer(PeerConnection pc, String fromId, String sdp, boolean можноПересобрать) {
        pc.setRemoteDescription(new SdpObserver() {
            @Override
            public void onSetSuccess() {
                Log.d(TAG, "Set remoteDescription for user " + fromId);
                pc.createAnswer(new SdpObserver() {
                    @Override
                    public void onCreateSuccess(SessionDescription answer) {
                        pc.setLocalDescription(new SdpObserver() {
                            @Override
                            public void onSetSuccess() {
                                Log.d(TAG, "Set localDescription (answer) for user " + fromId);
                                sendSignal(createSignalJson("answer", answer, fromId));
                                Log.d(TAG, "Sent answer to user " + fromId);
                                // [Изменено] Обновляем состояние на STABLE после успешной отправки answer
                                signalingStates.put(fromId, PeerConnection.SignalingState.STABLE);
                            }
                            @Override
                            public void onSetFailure(String error) {
                                Log.e(TAG, "Failed to set local description for user " + fromId + ": " + error);
                                runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to send answer to user " + fromId, Toast.LENGTH_SHORT).show());
                            }
                            @Override
                            public void onCreateSuccess(SessionDescription sdp) {}
                            @Override
                            public void onCreateFailure(String error) {}
                        }, answer);
                    }
                    @Override
                    public void onCreateFailure(String error) {
                        Log.e(TAG, "Failed to create answer for user " + fromId + ": " + error);
                        runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to create answer for user " + fromId, Toast.LENGTH_SHORT).show());
                    }
                    @Override
                    public void onSetSuccess() {}
                    @Override
                    public void onSetFailure(String error) {}
                }, new MediaConstraints());
            }
            @Override
            public void onSetFailure(String error) {
                Log.e(TAG, "Failed to set remote description for user " + fromId + ": " + error);
                if (можноПересобрать && error != null && error.contains("m-lines")) {
                    Log.w(TAG, "Пересобираем связь с " + fromId + ": его предложение не ложится на нашу старую");
                    runOnUiThread(() -> {
                        PeerConnection старая = peerConnections.remove(fromId);
                        if (старая != null) старая.close();
                        signalingStates.remove(fromId);
                        sentOffers.remove(fromId);
                        videoTrackSenders.remove(fromId);
                        initializePeerConnection(fromId, false);
                        PeerConnection свежая = peerConnections.get(fromId);
                        if (свежая != null) {
                            processOffer(свежая, fromId, sdp, false);
                        } else {
                            Log.e(TAG, "Не вышло пересобрать связь с " + fromId);
                        }
                    });
                    return;
                }
                runOnUiThread(() -> Toast.makeText(GroupCallActivity.this, "Failed to process offer from user " + fromId, Toast.LENGTH_SHORT).show());
            }
            @Override
            public void onCreateSuccess(SessionDescription sdp) {}
            @Override
            public void onCreateFailure(String error) {}
        }, new SessionDescription(SessionDescription.Type.OFFER, sdp));
    }

    /** Страж для собеседника: заводится один раз и живёт до конца звонка. */
    private com.example.unlimitedpossibilities12.messenger.notife.CallGuard guardFor(String partnerId) {
        if (partnerId == null) return null;
        com.example.unlimitedpossibilities12.messenger.notife.CallGuard guard = guards.get(partnerId);
        if (guard != null) return guard;
        guard = new com.example.unlimitedpossibilities12.messenger.notife.CallGuard(
                this, String.valueOf(currentUserId));
        guards.put(partnerId, guard);
        guardStates.put(partnerId, guard.state());
        // Ключи собеседника спрашиваем у сервера в своём потоке; своей
        // подписи это не мешает — свой ключ лежит на устройстве
        guard.prepare(partnerId, () -> runOnUiThread(() -> {
            guardStates.put(partnerId, guards.get(partnerId).state());
            updateSecurityLine(partnerId);
        }));
        return guard;
    }

    /**
     * Проверить подпись собеседника. Не сошлась — рвём соединение только с
     * ним: остальные в звонке не виноваты и продолжают говорить.
     */
    private boolean verifyFrom(String fromId, String sdp, String signature, String senderDeviceId) {
        com.example.unlimitedpossibilities12.messenger.notife.CallGuard guard = guardFor(fromId);
        if (guard == null) return false;
        com.example.unlimitedpossibilities12.messenger.notife.CallGuard.State state =
                guard.verify(sdp, signature, senderDeviceId);
        guardStates.put(fromId, state);
        runOnUiThread(() -> updateSecurityLine(fromId));
        if (state == com.example.unlimitedpossibilities12.messenger.notife.CallGuard.State.FAILED) {
            Log.e(TAG, "Подпись участника " + fromId + " не сошлась — отключаем его");
            runOnUiThread(() -> Toast.makeText(this,
                    "Could not verify one of the participants — they were disconnected",
                    Toast.LENGTH_LONG).show());
            PeerConnection pc = peerConnections.get(fromId);
            if (pc != null) {
                pc.close();
                peerConnections.remove(fromId);
            }
            return true;
        }
        return false;
    }

    /** Подпись под именем участника обновляется, когда что-то выяснилось. */
    private void updateSecurityLine(String partnerId) {
        if (participantsAdapter == null) return;
        java.util.Map<String, String> words = new java.util.HashMap<>();
        for (java.util.Map.Entry<String,
                com.example.unlimitedpossibilities12.messenger.notife.CallGuard.State> entry
                : guardStates.entrySet()) {
            words.put(entry.getKey(), shortWord(entry.getValue()));
        }
        participantsAdapter.setSecurity(words);
    }

    /**
     * Короткая подпись о защите — те же слова, что в обычном звонке, но без
     * начального «Encrypted». В обычном звонке строка стоит сама по себе, и
     * «Encrypted · verified» читается верно; здесь она приписывается к «in
     * the call», и выходило «in the call · Encrypted · verified» — одно и то
     * же сказано дважды на тесной строке.
     */
    private String shortWord(com.example.unlimitedpossibilities12.messenger.notife.CallGuard.State state) {
        String word = securityWord(state);
        String prefix = getString(R.string.call_security_encrypted) + " · ";
        return word.startsWith(prefix) ? word.substring(prefix.length()) : word;
    }

    private String securityWord(com.example.unlimitedpossibilities12.messenger.notife.CallGuard.State state) {
        if (state == null) return getString(R.string.call_security_checking);
        switch (state) {
            case CONFIRMED: return getString(R.string.call_security_confirmed);
            case VERIFIED: return getString(R.string.call_security_verified);
            case NEW_DEVICE: return getString(R.string.call_security_new_device);
            case CHANGED: return getString(R.string.call_security_changed);
            case FAILED: return getString(R.string.call_security_failed);
            case ENCRYPTED: return getString(R.string.call_security_encrypted);
            default: return getString(R.string.call_security_checking);
        }
    }

    /** Код для сверки голосом — по долгому нажатию на участника. */
    private void showParticipantCode(String partnerId) {
        com.example.unlimitedpossibilities12.messenger.notife.CallGuard guard = guards.get(partnerId);
        if (guard == null) return;
        // Показываем обе записи кода — значками и цифрами, как в обычном
        // звонке: собеседник может читать любую, лишь бы сошлось
        String code = guard.fingerprint();
        String digits = guard.fingerprintDigits();
        String name = participants.stream()
                .filter(u -> String.valueOf(u.getId()).equals(partnerId))
                .map(User::getVisibleName)
                .findFirst()
                .orElse("участник");
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Code with " + name)
                .setMessage((code == null ? "—" : code + "\n" + (digits == null ? "" : digits))
                        + "\n\nRead it aloud. If it is the same on both sides, nobody swapped the keys.")
                .setNegativeButton("Close", null)
                .setPositiveButton("It matches", (dialog, which) -> {
                    guard.confirmByCode();
                    guardStates.put(partnerId, guard.state());
                    updateSecurityLine(partnerId);
                })
                .show();
    }

    private JSONObject createSignalJson(String type, Object data, String to) {
        JSONObject message = new JSONObject();
        JSONObject signal = new JSONObject();
        try {
            signal.put("type", type);
            if (data instanceof SessionDescription) {
                String sdp = ((SessionDescription) data).description;
                signal.put("sdp", sdp);
                // Своё описание соединения подписываем для того, кому шлём:
                // он проверит подпись и увидит подмену ключа
                com.example.unlimitedpossibilities12.messenger.notife.CallGuard guard = guardFor(to);
                if (guard != null) {
                    String signature = guard.sign(sdp);
                    if (signature != null) signal.put("signature", signature);
                    signal.put("deviceId", guard.deviceId());
                }
            } else if (data instanceof String) {
                // Короткая весть вроде «позвали такого-то» несёт лишь номер
                signal.put("peers", (String) data);
            } else if (data instanceof IceCandidate) {
                IceCandidate candidate = (IceCandidate) data;
                JSONObject iceCandidate = new JSONObject();
                iceCandidate.put("candidate", candidate.sdp);
                iceCandidate.put("sdpMid", candidate.sdpMid);
                iceCandidate.put("sdpMLineIndex", candidate.sdpMLineIndex);
                signal.put("iceCandidate", iceCandidate);
            }
            message.put("from", currentUserId);
            message.put("signal", signal);
            if (to != null) {
                message.put("to", to);
            }
        } catch (JSONException e) {
            Log.e(TAG, "Error creating signal JSON: " + e.getMessage());
        }
        return message;
    }

    private void sendSignal(JSONObject signalMessage) {
        if (roomId == null) {
            Log.e(TAG, "Cannot send signal: roomId is null");
            runOnUiThread(() -> Toast.makeText(this, "Connection error: roomId is missing", Toast.LENGTH_SHORT).show());
            return;
        }
        if (stompClient != null && stompClient.isConnected()) {
            String jsonBody = signalMessage.toString();
            Log.d(TAG, "Sending signal to /app/groupSignal/" + roomId + ": " + jsonBody);
            stompClient.send("/app/groupSignal/" + roomId, jsonBody)
                    .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                    .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                    .subscribe(
                            () -> Log.d(TAG, "Signal sent successfully to /app/groupSignal/" + roomId + ": " + jsonBody),
                            throwable -> Log.e(TAG, "Error sending signal to /app/groupSignal/" + roomId + ": " + throwable.getMessage())
                    );
        } else {
            Log.e(TAG, "STOMP client not connected for roomId: " + roomId);
            runOnUiThread(() -> Toast.makeText(this, "Connection lost", Toast.LENGTH_SHORT).show());
        }
    }

    private void sendReadySignal() {
        if (localAudioTrack == null) {
            /*
             * Звук ещё не поднялся — подождём и попробуем снова.
             *
             * Прежде здесь всё обрывалось: при переходе из разговора вдвоём
             * общий экран открывается раньше, чем создаётся своя звуковая
             * дорожка, и «я готов» не уходило вовсе. Собеседники не узнавали
             * о нас, разговор считался несостоявшимся и закрывался.
             */
            if (readyRetries < 20) {
                readyRetries++;
                Log.d(TAG, "Звук ещё не готов — повторим «я готов» (" + readyRetries + ")");
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(this::sendReadySignal, 500);
            } else {
                Log.e(TAG, "localAudioTrack is null, cannot send ready signal");
                runOnUiThread(() -> Toast.makeText(this, "Audio not initialized", Toast.LENGTH_SHORT).show());
            }
            return;
        }
        readyRetries = 0;

        // Создаём PeerConnection только для инициатора
        if (!peerConnections.containsKey(String.valueOf(initiatorId))) {
            initializePeerConnection(String.valueOf(initiatorId), false);
            Log.d(TAG, "Initialized PeerConnection for initiator: " + initiatorId + " in sendReadySignal");
        }

        // Отправляем сигнал ready инициатору
        sendSignal(createSignalJson("ready", null, String.valueOf(initiatorId)));
        Log.d(TAG, "Sent ready signal to initiator: " + initiatorId);

        // Неинициатор адресует ready и acceptCall только инициатору, и остальные
        // участники их отбрасывают как «не мне». Из-за этого ветки, рассылающие
        // offer остальным, у него никогда не срабатывали: звонок так и не
        // начинался (isCallStarted оставался false), и он лишь отвечал на чужие
        // offer. С браузерами это проходило незаметно — они шлют offer всем, —
        // а два Android-участника не связывались друг с другом вообще.
        // Поэтому запускаем звонок сами, если сигнализация этого не сделала.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!isCallStarted && !isCallEnded) {
                Log.d(TAG, "Ready отправлен, но звонок не стартовал по сигнализации — "
                        + "запускаем локально, чтобы разослать offer всем участникам");
                checkPermissionsAndStartCall();
            }
        }, 2000);
    }

    private void endCall() {

        if (isScreenOn) прекратитьПоказЭкрана();
        if (isCallEnded) {
            return;
        }
        isCallEnded = true;

        // Отправка сигнала завершения всем участникам
        if (stompClient != null && stompClient.isConnected()) {
            for (User user : participants) {
                // Всем, кроме себя.
                //
                // Прежде здесь стояло «всем, кроме заводившего звонок», и это
                // было верно только для него самого. Уходил кто-то другой —
                // и сообщение уходило ему же в руки, а заводившему не
                // доставалось вовсе: он так и сидел в разговоре с человеком,
                // который уже положил трубку.
                if (!String.valueOf(user.getId()).equals(currentUserId)) {
                    sendSignal(createSignalJson("endCall", null, String.valueOf(user.getId())));
                }
            }
        }

        // Остановка таймеров
        if (timerHandler != null && timerRunnable != null) {
            timerHandler.removeCallbacks(timerRunnable);
            timerHandler = null;
            timerRunnable = null;
        }
        if (timeHandler != null && timeRunnable != null) {
            timeHandler.removeCallbacks(timeRunnable);
            timeHandler = null;
            timeRunnable = null;
        }
        if (currentTimeHandler != null && currentTimeRunnable != null) {
            currentTimeHandler.removeCallbacks(currentTimeRunnable);
            currentTimeHandler = null;
            currentTimeRunnable = null;
        }

        // [ДОБАВЛЕНО]: Остановка периодической проверки соединений
        if (connectionCheckHandler != null && connectionCheckRunnable != null) {
            connectionCheckHandler.removeCallbacks(connectionCheckRunnable);
            connectionCheckHandler = null;
            connectionCheckRunnable = null;
            Log.d(TAG, "Cleared connection check handler");
        }

        // Отписка от топика
        if (roomSubscription != null && !roomSubscription.isDisposed()) {
            roomSubscription.dispose();
            roomSubscription = null;
        }

        // Остановка статистики
        if (statsHandler != null && statsRunnable != null) {
            statsHandler.removeCallbacks(statsRunnable);
            statsHandler = null;
            statsRunnable = null;
        }

        // Очистка видеопотоков
        cleanupCamera(); // Вызываем cleanupCamera для очистки видеоресурсов
        videoTrackSenders.clear(); // Очищаем коллекцию RtpSender
        // Удалённые дорожки принадлежат PeerConnection — их нельзя освобождать
        // самим, иначе процесс падает по SIGABRT. Просто забываем ссылки,
        // а нативные объекты освободит pc.dispose() ниже.
        remoteVideoTracks.clear();
        // remoteEglBase освобождаем первым: его контекст разделяет ресурсы
        // с localEglBase, поэтому родительский контекст должен пережить дочерний.
        if (remoteEglBase != null) {
            remoteEglBase.release();
            remoteEglBase = null;
        }
        if (localEglBase != null) {
            // localEglBase.release() здесь не вызываем: контекст общий
            // для всего приложения, его же держит завод соединений
            localEglBase = null;
        }

        // Освобождение WebRTC
        for (PeerConnection pc : peerConnections.values()) {
            if (pc != null) {
                try {
                    pc.close();
                    pc.dispose();
                } catch (Exception e) {
                    Log.e(TAG, "Error disposing PeerConnection: " + e.getMessage(), e);
                }
            }
        }
        peerConnections.clear();
        signalingStates.clear();

        if (localAudioTrack != null) {
            try {
                localAudioTrack.setEnabled(false);
                localAudioTrack.dispose();
            } catch (Exception e) {
                Log.e(TAG, "Error disposing AudioTrack: " + e.getMessage(), e);
            }
            localAudioTrack = null;
        }

        if (audioSource != null) {
            try {
                audioSource.dispose();
            } catch (Exception e) {
                Log.e(TAG, "Error disposing AudioSource: " + e.getMessage(), e);
            }
            audioSource = null;
        }

        if (peerConnectionFactory != null) {
            try {
                /*
                 * Завод не сносим: он общий и живёт, пока живёт
                 * приложение. Прежде его рушили в конце каждого
                 * разговора, и звуковой поток внутри него падал следом.
                 */
                peerConnectionFactory = null;
            } catch (Exception e) {
                Log.e(TAG, "Error disposing PeerConnectionFactory: " + e.getMessage(), e);
            }
            peerConnectionFactory = null;
        }

        // Остановка рингтона
        if (ringtonePlayer != null) {
            try {
                if (ringtonePlayer.isPlaying()) {
                    ringtonePlayer.stop();
                }
                ringtonePlayer.release();
            } catch (Exception e) {
                Log.e(TAG, "Error releasing ringtonePlayer: " + e.getMessage(), e);
            }
            ringtonePlayer = null;
        }

        // Сброс аудио
        if (audioManager != null) {
            try {
                audioManager.setMode(AudioManager.MODE_NORMAL);
                audioManager.setSpeakerphoneOn(false);
            } catch (Exception e) {
                Log.e(TAG, "Error resetting AudioManager: " + e.getMessage(), e);
            }
            audioManager = null;
        }

        currentRoomId = null;
        досылкаРучка.removeCallbacks(досылкаКруг);
        Log.d(TAG, "Call ended, resources released");
        isCallStarted = false; // Сбрасываем isCallStarted перед сохранением
        saveCall("completed");
        finish();
    }

    private static final String PREFS_GROUP_CALL = "group_call";
    private static final String PREF_TILE_MODE = "tile_mode";

    /** Форма плиток, выбранная в прошлый раз. По умолчанию — автоподбор. */
    private String loadSavedTileMode() {
        return getSharedPreferences(PREFS_GROUP_CALL, MODE_PRIVATE)
                .getString(PREF_TILE_MODE, VideoParticipantsAdapter.MODE_AUTO);
    }

    /** Переключает форму плиток по кругу Auto → Wide → Tall и запоминает выбор. */
    private void cycleTileMode() {
        String current = videoParticipantsAdapter.getTileMode();
        String next;
        if (VideoParticipantsAdapter.MODE_AUTO.equals(current)) {
            next = VideoParticipantsAdapter.MODE_LANDSCAPE;
        } else if (VideoParticipantsAdapter.MODE_LANDSCAPE.equals(current)) {
            next = VideoParticipantsAdapter.MODE_PORTRAIT;
        } else {
            next = VideoParticipantsAdapter.MODE_AUTO;
        }

        videoParticipantsAdapter.setTileMode(next);
        getSharedPreferences(PREFS_GROUP_CALL, MODE_PRIVATE).edit()
                .putString(PREF_TILE_MODE, next)
                .apply();
        updateTileModeButton();
    }

    /** Подписывает кнопку текущим режимом и показывает её только в видео-режиме. */
    private void updateTileModeButton() {
        TextView tileModeButton = findViewById(R.id.tile_mode_button);
        if (tileModeButton == null) return;

        String mode = videoParticipantsAdapter.getTileMode();
        String label;
        if (VideoParticipantsAdapter.MODE_LANDSCAPE.equals(mode)) {
            label = getString(R.string.call_tile_wide);
        } else if (VideoParticipantsAdapter.MODE_PORTRAIT.equals(mode)) {
            label = getString(R.string.call_tile_tall);
        } else {
            label = getString(R.string.call_tile_auto);
        }

        tileModeButton.setText(label);
        tileModeButton.setVisibility(isVideoMode ? View.VISIBLE : View.GONE);
    }

    // [ДОБАВЛЕНО]: Переключение между аудио- и видеовкладками
    /** Камера с нижнего ряда: вид переключается сам. */
    private void toggleCameraFromBar() {
        if (!isCameraOn) {
            if (!isVideoMode) toggleMode();      // показать плитки
            toggleCamera();                      // и включить камеру
        } else {
            toggleCamera();                      // выключить камеру
            // Никто больше не показывает картинку — возвращаемся к именам
            if (isVideoMode && remoteVideoTracks.isEmpty()) toggleMode();
        }
    }

    private void toggleMode() {
        isVideoMode = !isVideoMode;
        updateTileModeButton();
        View tileMode = findViewById(R.id.tile_mode_button);
        if (tileMode != null) tileMode.setVisibility(isVideoMode ? View.VISIBLE : View.GONE);
        ImageView toggleModeButton = findViewById(R.id.toggle_mode_button);
        RecyclerView videoGrid = findViewById(R.id.video_grid);

        if (isVideoMode) {
            /*
             * Кнопка показывает свою камеру, а не вид экрана. Прежде она
             * белела от перехода к плиткам, и человек читал это как
             * «камера включена», хотя камера молчала.
             */
            paintButton(toggleModeButton, isCameraOn);
            toggleModeButton.setImageResource(
                    isCameraOn ? R.drawable.ic_videocam_off : R.drawable.ic_video_call);
            participantsRecyclerView.setVisibility(View.GONE);
            videoGrid.setVisibility(View.VISIBLE);
            // Уголка в группе нет: своя картинка идёт плиткой в сетке
            localVideoCard.setVisibility(View.GONE);
            // Принудительное обновление UI
            videoGrid.requestLayout();
            videoGrid.invalidate();
            if (isCameraOn && localVideoTrack != null) {
                runOnUiThread(() -> {
                    if (localVideoView.getHolder().getSurface().isValid()) {
                        localVideoTrack.removeSink(localVideoView);
                        localVideoTrack.addSink(localVideoView);
                        localVideoView.setVisibility(View.VISIBLE);
                        localNoVideoText.setVisibility(View.GONE);
                        localVideoView.requestLayout();
                        localVideoView.invalidate();
                        Log.d(TAG, "toggleMode: Reattached localVideoTrack to localVideoView in video mode, surface valid=" + localVideoView.getHolder().getSurface().isValid());
                    } else {
                        Log.w(TAG, "toggleMode: Surface not valid in video mode");
                        localNoVideoText.setVisibility(View.VISIBLE);
                        Toast.makeText(this, "Surface not ready in video mode", Toast.LENGTH_SHORT).show();
                    }
                });
            }
            Log.d(TAG, "toggleMode: Switched to video mode, set icon to ic_microphone, videoGrid width=" + videoGrid.getWidth() + ", height=" + videoGrid.getHeight());
        } else {
            paintButton(toggleModeButton, isCameraOn);
            toggleModeButton.setImageResource(
                    isCameraOn ? R.drawable.ic_videocam_off : R.drawable.ic_video_call);
            participantsRecyclerView.setVisibility(View.VISIBLE);
            videoGrid.setVisibility(View.GONE);
            localVideoCard.setVisibility(View.GONE);
            Log.d(TAG, "toggleMode: Switched to audio mode");
        }
        toggleModeButton.setVisibility(View.VISIBLE);
        Log.d(TAG, "toggleMode: Completed, isVideoMode=" + isVideoMode + ", button visibility=" + (toggleModeButton.getVisibility() == View.VISIBLE ? "VISIBLE" : "INVISIBLE"));
    }

    /* ───── Показ своего экрана в групповом разговоре ─────
       Место под картинку у каждого собеседника своё, но дорожка одна
       на всех: кладём её в каждое место. Где места ещё нет — заводим
       и договариваемся только о таких.

       Шлём экран поскромнее, чем в разговоре вдвоём: при пятерых
       телефон кодирует свою картинку четырежды, и это ему тяжело. */
    private static final int СОГЛАСИЕ_НА_ЭКРАН = 4413;
    private boolean isScreenOn = false;
    private ImageView screenButton;
    private org.webrtc.VideoCapturer screenCapturer;
    private org.webrtc.VideoSource screenSource;
    private org.webrtc.SurfaceTextureHelper screenHelper;
    private org.webrtc.VideoTrack screenTrack;

    private void toggleScreen() {
        if (isScreenOn) {
            executor.execute(this::прекратитьПоказЭкрана);
            return;
        }
        android.media.projection.MediaProjectionManager управляющий =
                (android.media.projection.MediaProjectionManager)
                        getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (управляющий == null) {
            Toast.makeText(this, "Screen sharing is not available", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivityForResult(управляющий.createScreenCaptureIntent(), СОГЛАСИЕ_НА_ЭКРАН);
    }

    @Override
    protected void onActivityResult(int запрос, int итог, Intent данные) {
        super.onActivityResult(запрос, итог, данные);
        if (запрос != СОГЛАСИЕ_НА_ЭКРАН) return;
        if (итог != RESULT_OK || данные == null) {
            Log.d(TAG, "Показ экрана отклонён");
            return;
        }
        // Служба переднего плана должна работать до начала съёмки
        com.example.unlimitedpossibilities12.messenger.notife.ScreenShareService.начать(this);
        executor.execute(() -> начатьПоказЭкрана(данные));
    }

    /** Камера была включена и погасла ради показа — вернём её, когда показ кончится. */
    private boolean камераЖдётПоказ = false;

    private void начатьПоказЭкрана(Intent согласие) {
        try {
            for (int i = 0; i < 40
                    && !com.example.unlimitedpossibilities12.messenger.notife.ScreenShareService.готова; i++) {
                try { Thread.sleep(50); } catch (InterruptedException ignored) { }
            }
            // Камера и экран занимают одно место: показ её гасит
            камераЖдётПоказ = false;
            if (isCameraOn) { камераЖдётПоказ = true; приостановитьКамеру(); }

            android.util.DisplayMetrics размеры = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(размеры);
            int ширина = Math.max(480, размеры.widthPixels / 2);
            int высота = Math.max(640, размеры.heightPixels / 2);

            screenCapturer = new org.webrtc.ScreenCapturerAndroid(согласие,
                    new android.media.projection.MediaProjection.Callback() {
                        @Override
                        public void onStop() {
                            Log.d(TAG, "Показ экрана прекращён системой");
                            executor.execute(GroupCallActivity.this::прекратитьПоказЭкрана);
                        }
                    });
            screenSource = peerConnectionFactory.createVideoSource(true);
            screenHelper = org.webrtc.SurfaceTextureHelper.create(
                    "GroupScreenThread", localEglBase.getEglBaseContext());
            screenCapturer.initialize(screenHelper, this, screenSource.getCapturerObserver());
            screenCapturer.startCapture(ширина, высота, 10);
            screenTrack = peerConnectionFactory.createVideoTrack("screen0", screenSource);
            screenTrack.setEnabled(true);

            разложитьКартинкуПоМестам(screenTrack);

            isScreenOn = true;
            runOnUiThread(() -> {
                обновитьВидКнопкиЭкрана();
                cameraStates.put(currentUserId, true);
                videoParticipantsAdapter.setCameraState(currentUserId, true);
                videoParticipantsAdapter.setVideoTrack(currentUserId, screenTrack);
            });
            for (User человек : participants) {
                String кому = String.valueOf(человек.getId());
                if (!кому.equals(currentUserId)) sendSignal(createSignalJson("screenOn", null, кому));
            }
            попытокРаскладки = 0;
        Log.d(TAG, "Показ экрана начат для " + currentUserId);
        } catch (Exception e) {
            Log.e(TAG, "Показать экран не вышло: " + e.getMessage(), e);
            isScreenOn = false;
            com.example.unlimitedpossibilities12.messenger.notife.ScreenShareService.закончить(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "Could not share the screen", Toast.LENGTH_SHORT).show();
                обновитьВидКнопкиЭкрана();
            });
        }
    }

    /** Положить дорожку экрана в место у каждого собеседника. */
    /* Линия с собеседником бывает занята переговорами ровно в тот
       миг, когда человек включил показ. Раньше такого собеседника
       просто пропускали, и он не видел экран до конца разговора.
       Теперь возвращаемся к нему, пока место не заведётся. */
    private final android.os.Handler повторРаскладки = new android.os.Handler(android.os.Looper.getMainLooper());
    private int попытокРаскладки = 0;

    private void вернутьсяКРаскладке(org.webrtc.VideoTrack дорожка) {
        if (дорожка == null || попытокРаскладки >= 12) return;
        попытокРаскладки++;
        повторРаскладки.postDelayed(() -> {
            org.webrtc.VideoTrack нынешняя = нынешняяКартинка();
            if (нынешняя != null) разложитьКартинкуПоМестам(нынешняя);
        }, 1200);
    }

    /** Что мы сейчас показываем: экран, камеру или ничего. */
    private org.webrtc.VideoTrack нынешняяКартинка() {
        if (isScreenOn && screenTrack != null) return screenTrack;
        if (isCameraOn && localVideoTrack != null) return localVideoTrack;
        return null;
    }

    private void разложитьКартинкуПоМестам(org.webrtc.VideoTrack дорожка) {
        for (Map.Entry<String, PeerConnection> запись : peerConnections.entrySet()) {
            String кому = запись.getKey();
            PeerConnection pc = запись.getValue();
            if (pc == null) continue;
            RtpSender место = videoTrackSenders.get(кому);
            if (место != null) {
                try {
                    место.setTrack(дорожка, false);
                    continue;
                } catch (Exception e) {
                    Log.w(TAG, "Место у " + кому + " не приняло дорожку: " + e.getMessage());
                    videoTrackSenders.remove(кому);
                }
            }
            if (дорожка == null) continue;
            if (pc.signalingState() != PeerConnection.SignalingState.STABLE) {
                Log.w(TAG, "Линия с " + кому + " занята, вернёмся к нему через мгновение");
                вернутьсяКРаскладке(дорожка);
                continue;
            }
            videoTrackSenders.put(кому, pc.addTrack(дорожка, Arrays.asList("stream0")));
            // О новом месте договариваемся: без этого дорожка никуда не пойдёт
            pc.createOffer(new SdpObserver() {
                @Override public void onCreateSuccess(SessionDescription предложение) {
                    pc.setLocalDescription(new SdpObserver() {
                        @Override public void onSetSuccess() {
                            sendSignal(createSignalJson("offer", предложение, кому));
                        }
                        @Override public void onSetFailure(String s) { Log.e(TAG, "setLocalDescription: " + s); }
                        @Override public void onCreateSuccess(SessionDescription s) { }
                        @Override public void onCreateFailure(String s) { }
                    }, предложение);
                }
                @Override public void onCreateFailure(String s) { Log.e(TAG, "createOffer: " + s); }
                @Override public void onSetSuccess() { }
                @Override public void onSetFailure(String s) { }
            }, new MediaConstraints());
        }
    }

    /** Прекратить показ: места остаются, дорожку из них вынимаем. */
    private void прекратитьПоказЭкрана() {
        boolean шёл = isScreenOn;
        isScreenOn = false;
        /* Если камера осталась включённой, место под картинку не пустеет,
           а возвращается камере: прежде вместе с показом у собеседников
           пропадала и она. */
        boolean хотелиКамеру = (isCameraOn || камераЖдётПоказ) && localVideoTrack != null;
        try {
            if (хотелиКамеру && !isCameraOn && videoCapturer != null) {
                // Камеру гасили ради показа — снова начинаем снимать
                try {
                    videoCapturer.startCapture(1280, 720, 30);
                    localVideoTrack.addSink(localVideoView);
                    synchronized (замокКамеры) { isCameraOn = true; }
                    runOnUiThread(() -> {
                        paintButton(findViewById(R.id.toggle_mode_button), true);
                        localVideoCard.setVisibility(View.VISIBLE);
                        localVideoView.setVisibility(View.VISIBLE);
                        localNoVideoText.setVisibility(View.GONE);
                    });
                } catch (Exception e) {
                    Log.w(TAG, "Камера не вернулась после показа: " + e.getMessage());
                    хотелиКамеру = false;
                }
            }
            камераЖдётПоказ = false;
            попытокРаскладки = 0;
            разложитьКартинкуПоМестам(хотелиКамеру ? localVideoTrack : null);
            if (screenTrack != null) {
                try { screenTrack.setEnabled(false); } catch (Exception ignored) { }
            }
            if (screenCapturer != null) {
                try { screenCapturer.stopCapture(); } catch (InterruptedException ignored) { }
                screenCapturer.dispose();
                screenCapturer = null;
            }
            if (screenTrack != null) { screenTrack.dispose(); screenTrack = null; }
            if (screenSource != null) { screenSource.dispose(); screenSource = null; }
            if (screenHelper != null) { screenHelper.dispose(); screenHelper = null; }
        } catch (Exception e) {
            Log.w(TAG, "Показ гасился с заминкой: " + e.getMessage());
        }
        com.example.unlimitedpossibilities12.messenger.notife.ScreenShareService.закончить(this);
        final boolean камераОсталась = хотелиКамеру && isCameraOn;
        if (!шёл) return;
        runOnUiThread(() -> {
            обновитьВидКнопкиЭкрана();
            cameraStates.put(currentUserId, камераОсталась);
            videoParticipantsAdapter.setCameraState(currentUserId, камераОсталась);
            if (камераОсталась) videoParticipantsAdapter.setVideoTrack(currentUserId, localVideoTrack);
        });
        for (User человек : participants) {
            String кому = String.valueOf(человек.getId());
            if (кому.equals(currentUserId)) continue;
            sendSignal(createSignalJson("screenOff", null, кому));
            if (камераОсталась) sendSignal(createSignalJson("cameraOn", null, кому));
        }
        Log.d(TAG, "Показ экрана прекращён для " + currentUserId);
    }

    private void обновитьВидКнопкиЭкрана() {
        if (screenButton == null) return;
        screenButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                isScreenOn ? 0xFFE2E8F0 : 0xFF1E293B));
        screenButton.setImageTintList(android.content.res.ColorStateList.valueOf(
                isScreenOn ? 0xFF0F172A : 0xFFE2E8F0));
    }

    private void toggleCamera() {
        Log.d(TAG, "toggleCamera: isCameraOn=" + isCameraOn + ", currentUserId=" + currentUserId);
        if (!isCameraOn) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "Camera permission not granted, requesting permission");
                ActivityCompat.requestPermissions(this, new String[]{android.Manifest.permission.CAMERA}, 2);
                return;
            }

            // Убедимся, что localVideoView и кнопка видимы
            runOnUiThread(() -> {
                /* Окошко держим на месте, но прозрачным: камера ждёт его
                   поверхность, а у спрятанного окошка её нет вовсе. Видно
                   себя будет в своей плитке в сетке. */
                /* Прозрачность такому окну не помогает: оно рисует своей
                   поверхностью поверх всего, и его картинка ложилась на
                   чужую плитку. Поэтому просто уводим его за край экрана —
                   поверхность у него есть, а видно его не будет. */
                localVideoCard.setVisibility(View.VISIBLE);
                localVideoCard.setTranslationX(-3000f);
                localVideoView.setVisibility(View.VISIBLE);
                localNoVideoText.setVisibility(View.VISIBLE);
                toggleCameraButton.setVisibility(View.GONE);
                                localVideoView.requestLayout();
                localVideoView.invalidate();
                Log.d(TAG, "toggleCamera: Set localVideoView and toggleCameraButton to VISIBLE before camera init");
            });

            executor.execute(() -> {
                Log.d(TAG, "toggleCamera: Starting camera initialization in executor thread");
                /*
                 * Если камера уже была построена в этом разговоре, её не
                 * нужно собирать заново: дорожка на месте у всех, довольно
                 * снова начать снимать.
                 */
                if (videoCapturer != null && localVideoTrack != null) {
                    try {
                        videoCapturer.startCapture(1280, 720, 30);
                        localVideoTrack.addSink(localVideoView);
                        synchronized (замокКамеры) { isCameraOn = true; }
                        cameraStates.put(currentUserId, true);
                        runOnUiThread(() -> {
                            paintButton(findViewById(R.id.toggle_mode_button), true);
                            // Своя картинка идёт в сетку, как у остальных
                            videoParticipantsAdapter.setCameraState(currentUserId, true);
                            videoParticipantsAdapter.setVideoTrack(currentUserId, localVideoTrack);
                        });
                        runOnUiThread(() -> {
                            toggleCameraButton.setImageResource(R.drawable.ic_videocam_off);
                            toggleCameraButton.setBackgroundTintList(
                                    android.content.res.ColorStateList.valueOf(0xFFFF4444));
                            localVideoCard.setVisibility(View.VISIBLE);
                            localVideoView.setVisibility(View.VISIBLE);
                            localNoVideoText.setVisibility(View.GONE);
                            toggleCameraButton.setVisibility(View.GONE);
                        });
                        /* Место под картинку могло уйти под показ экрана,
                           поэтому возвращаем в него камеру. */
                        попытокРаскладки = 0;
                        разложитьКартинкуПоМестам(localVideoTrack);
                        for (User user : participants) {
                            String userId = String.valueOf(user.getId());
                            if (!userId.equals(currentUserId)) {
                                sendSignal(createSignalJson("cameraOn", null, userId));
                            }
                        }
                        Log.d(TAG, "Съёмка возобновлена, картинка возвращена на место");
                        return;
                    } catch (Exception e) {
                        Log.e(TAG, "Возобновить съёмку не вышло, собираем заново: " + e.getMessage());
                        cleanupCamera();
                    }
                }
                try {
                    // Очистка предыдущих ресурсов
                    cleanupCamera();

                    // Ожидание готовности поверхности
                    final int maxSurfaceRetries = 5;
                    final long surfaceRetryDelayMs = 500;
                    AtomicBoolean surfaceReady = new AtomicBoolean(false);
                    for (int i = 0; i < maxSurfaceRetries; i++) {
                        if (localVideoView.getHolder().getSurface().isValid()) {
                            surfaceReady.set(true);
                            Log.d(TAG, "toggleCamera: Surface is valid on attempt " + (i + 1));
                            break;
                        }
                        Log.w(TAG, "toggleCamera: Surface not valid on attempt " + (i + 1) + ", retrying in " + surfaceRetryDelayMs + "ms");
                        try {
                            Thread.sleep(surfaceRetryDelayMs);
                        } catch (InterruptedException e) {
                            Log.e(TAG, "Interrupted while waiting for surface: " + e.getMessage());
                        }
                    }

                    if (!surfaceReady.get()) {
                        Log.e(TAG, "localVideoView surface is not valid after " + maxSurfaceRetries + " retries");
                        runOnUiThread(() -> {
                            Toast.makeText(this, "Video surface not ready after retries", Toast.LENGTH_LONG).show();
                            localVideoView.setVisibility(View.VISIBLE);
                            localVideoView.clearImage();
                            localNoVideoText.setVisibility(View.VISIBLE);
                            toggleCameraButton.setVisibility(View.GONE);
                                                    });
                        return;
                    }

                    // Инициализация камеры
                    Camera2Enumerator cameraEnumerator = new Camera2Enumerator(this);
                    String[] deviceNames = cameraEnumerator.getDeviceNames();
                    if (deviceNames.length == 0) {
                        Log.e(TAG, "No cameras available");
                        runOnUiThread(() -> {
                            Toast.makeText(this, "No camera available", Toast.LENGTH_SHORT).show();
                            localVideoView.setVisibility(View.VISIBLE);
                            localVideoView.clearImage();
                            localNoVideoText.setVisibility(View.VISIBLE);
                            toggleCameraButton.setVisibility(View.GONE);
                                                    });
                        return;
                    }
                    String cameraName = null;
                    for (String deviceName : deviceNames) {
                        if (cameraEnumerator.isFrontFacing(deviceName)) {
                            cameraName = deviceName;
                            break;
                        }
                    }
                    if (cameraName == null) {
                        cameraName = deviceNames[0];
                    }
                    Log.d(TAG, "Using camera: " + cameraName);

                    videoCapturer = cameraEnumerator.createCapturer(cameraName, new CameraVideoCapturer.CameraEventsHandler() {
                        @Override
                        public void onCameraError(String errorDescription) {
                            Log.e(TAG, "Camera error for userId=" + currentUserId + ": " + errorDescription);
                            runOnUiThread(() -> {
                                Toast.makeText(GroupCallActivity.this, "Camera error: " + errorDescription, Toast.LENGTH_SHORT).show();
                                localVideoView.setVisibility(View.VISIBLE);
                                localVideoView.clearImage();
                                localNoVideoText.setVisibility(View.VISIBLE);
                                toggleCameraButton.setImageResource(R.drawable.ic_video_call);
                                toggleCameraButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x80FFFFFF));
                                toggleCameraButton.setVisibility(View.GONE);
                                                            });
                        }
                        @Override
                        public void onCameraDisconnected() {
                            Log.e(TAG, "Camera disconnected for userId=" + currentUserId);
                            runOnUiThread(() -> {
                                localVideoView.setVisibility(View.VISIBLE);
                                localVideoView.clearImage();
                                localNoVideoText.setVisibility(View.VISIBLE);
                                toggleCameraButton.setImageResource(R.drawable.ic_video_call);
                                toggleCameraButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x80FFFFFF));
                                toggleCameraButton.setVisibility(View.GONE);
                                                            });
                        }
                        @Override
                        public void onCameraFreezed(String errorDescription) {
                            Log.e(TAG, "Camera freezed for userId=" + currentUserId + ": " + errorDescription);
                            runOnUiThread(() -> {
                                localVideoView.setVisibility(View.VISIBLE);
                                localVideoView.clearImage();
                                localNoVideoText.setVisibility(View.VISIBLE);
                                toggleCameraButton.setImageResource(R.drawable.ic_video_call);
                                toggleCameraButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x80FFFFFF));
                                toggleCameraButton.setVisibility(View.GONE);
                                                            });
                        }
                        @Override
                        public void onCameraOpening(String cameraName) {
                            Log.d(TAG, "Camera opening: " + cameraName + " for userId=" + currentUserId);
                        }
                        @Override
                        public void onFirstFrameAvailable() {
                            Log.d(TAG, "First frame available from camera for userId=" + currentUserId + ", localVideoTrack state=" + (localVideoTrack != null ? localVideoTrack.state() : "null"));
                            isVideoTrackReady.set(true);
                            runOnUiThread(() -> {
                                Log.d(TAG, "onFirstFrameAvailable: Surface valid=" + localVideoView.getHolder().getSurface().isValid());
                                localVideoView.setVisibility(View.VISIBLE);
                                localNoVideoText.setVisibility(View.GONE);
                                localVideoView.requestLayout();
                                localVideoView.invalidate();
                                toggleCameraButton.setVisibility(View.GONE);
                                                                // Минимальная корректировка позиции кнопки
                                toggleCameraButton.post(() -> {
                                    FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) toggleCameraButton.getLayoutParams();
                                    params.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.END;
                                    params.setMargins(0, 0, (int) (4 * getResources().getDisplayMetrics().density), (int) (2 * getResources().getDisplayMetrics().density));
                                    toggleCameraButton.setLayoutParams(params);
                                    Log.d(TAG, "toggleCameraButton position fixed: gravity=bottom|end, margins=4dp");
                                });
                            });
                        }
                        @Override
                        public void onCameraClosed() {
                            Log.d(TAG, "Camera closed for userId=" + currentUserId);
                            runOnUiThread(() -> {
                                localVideoView.setVisibility(View.VISIBLE);
                                localVideoView.clearImage();
                                localNoVideoText.setVisibility(View.VISIBLE);
                                toggleCameraButton.setImageResource(R.drawable.ic_video_call);
                                toggleCameraButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x80FFFFFF));
                                toggleCameraButton.setVisibility(View.GONE);
                                                            });
                        }
                    });

                    surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", localEglBase.getEglBaseContext());
                    if (surfaceTextureHelper == null) {
                        Log.e(TAG, "Failed to create SurfaceTextureHelper");
                        runOnUiThread(() -> {
                            Toast.makeText(this, "Failed to create SurfaceTextureHelper", Toast.LENGTH_SHORT).show();
                            localVideoView.setVisibility(View.VISIBLE);
                            localVideoView.clearImage();
                            localNoVideoText.setVisibility(View.VISIBLE);
                            toggleCameraButton.setVisibility(View.GONE);
                                                    });
                        return;
                    }
                    surfaceTextureHelper.setTextureSize(1280, 720);
                    Log.d(TAG, "Created SurfaceTextureHelper: isTextureInUse=" + surfaceTextureHelper.isTextureInUse());

                    // Создание VideoSource
                    videoSource = peerConnectionFactory.createVideoSource(videoCapturer.isScreencast());
                    if (videoSource == null) {
                        Log.e(TAG, "Failed to create VideoSource");
                        runOnUiThread(() -> {
                            Toast.makeText(this, "Failed to create VideoSource", Toast.LENGTH_SHORT).show();
                            localVideoView.setVisibility(View.VISIBLE);
                            localVideoView.clearImage();
                            localNoVideoText.setVisibility(View.VISIBLE);
                            toggleCameraButton.setVisibility(View.GONE);
                                                    });
                        return;
                    }
                    Log.d(TAG, "Created VideoSource: not null");

                    // Создание localVideoTrack
                    localVideoTrack = peerConnectionFactory.createVideoTrack("video_" + System.currentTimeMillis(), videoSource);
                    localVideoTrack.setEnabled(true);
                    Log.d(TAG, "Created localVideoTrack: not null");

                    // VideoProcessor
                    VideoProcessor videoProcessor = new VideoProcessor() {
                        private VideoSink sink = null;

                        @Override
                        public void onFrameCaptured(VideoFrame frame) {
                            Log.d(TAG, "VideoSource: Frame captured, format=" + frame.getBuffer().getClass().getSimpleName());
                            if (!(frame.getBuffer() instanceof org.webrtc.VideoFrame.I420Buffer)) {
                                org.webrtc.VideoFrame.Buffer i420Buffer = frame.getBuffer().toI420();
                                if (i420Buffer != null) {
                                    frame = new VideoFrame(i420Buffer, frame.getRotation(), frame.getTimestampNs());
                                } else {
                                    Log.e(TAG, "Failed to convert frame to I420, original format=" + frame.getBuffer().getClass().getSimpleName());
                                    return;
                                }
                            }
                            if (sink != null) {
                                sink.onFrame(frame);
                            } else {
                                Log.w(TAG, "VideoProcessor: No sink set for frame");
                            }
                        }

                        @Override
                        public void setSink(VideoSink sink) {
                            this.sink = sink;
                        }

                        @Override
                        public void onCapturerStarted(boolean success) {
                            Log.d(TAG, "VideoProcessor: Capturer started, success=" + success);
                        }

                        @Override
                        public void onCapturerStopped() {
                            Log.d(TAG, "VideoProcessor: Capturer stopped");
                        }
                    };
                    videoSource.setVideoProcessor(videoProcessor);

                    // Механизм повторных попыток рендеринга
                    final int maxRenderRetries = 5;
                    final long renderRetryDelayMs = 1000;
                    AtomicBoolean isRendering = new AtomicBoolean(false);
                    Handler handler = new Handler(Looper.getMainLooper());
                    Runnable renderRetryRunnable = new Runnable() {
                        int attempt = 1;
                        @Override
                        public void run() {
                            if (isRendering.get() || attempt > maxRenderRetries) {
                                if (!isRendering.get()) {
                                    Log.e(TAG, "Failed to render video after " + maxRenderRetries + " attempts");
                                    runOnUiThread(() -> {
                                        Toast.makeText(GroupCallActivity.this, "Failed to render video after retries", Toast.LENGTH_LONG).show();
                                        localVideoView.setVisibility(View.VISIBLE);
                                        localVideoView.clearImage();
                                        localNoVideoText.setVisibility(View.VISIBLE);
                                        toggleCameraButton.setVisibility(View.GONE);
                                                                            });
                                }
                                return;
                            }

                            Log.d(TAG, "Attempt " + attempt + " to initialize and render localVideoView");
                            runOnUiThread(() -> {
                                try {
                                    // Освобождаем и повторно инициализируем localVideoView
                                    localVideoView.release();
                                    localVideoView.init(localEglBase.getEglBaseContext(), new RendererCommon.RendererEvents() {
                                        @Override
                                        public void onFirstFrameRendered() {
                                            Log.d(TAG, "localVideoView: First frame rendered on attempt " + attempt);
                                            isRendering.set(true);
                                            runOnUiThread(() -> {
                                                localVideoView.setVisibility(View.VISIBLE);
                                                localNoVideoText.setVisibility(View.GONE);
                                                toggleCameraButton.setVisibility(View.GONE);
                                                                                            });
                                        }
                                        @Override
                                        public void onFrameResolutionChanged(int videoWidth, int videoHeight, int rotation) {
                                            Log.d(TAG, "localVideoView: Resolution changed: " + videoWidth + "x" + videoHeight + ", rotation=" + rotation);
                                        }
                                    });
                                    localVideoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
                                    localVideoView.setEnableHardwareScaler(false); // см. пояснение выше
                                    localVideoView.setMirror(true);
                                    localVideoView.setZOrderMediaOverlay(true);
                                    localVideoView.setVisibility(View.VISIBLE);
                                    localNoVideoText.setVisibility(View.GONE);
                                    toggleCameraButton.setVisibility(View.GONE);
                                                                        Log.d(TAG, "Reinitialized localVideoView on attempt " + attempt + ", surface valid=" + localVideoView.getHolder().getSurface().isValid());

                                    // Привязываем localVideoTrack, если готов
                                    if (isVideoTrackReady.get() && localVideoView.getHolder().getSurface().isValid()) {
                                        localVideoTrack.addSink(localVideoView);
                                        localVideoTrack.addSink(new VideoSink() {
                                            @Override
                                            public void onFrame(VideoFrame frame) {
                                                Log.d(TAG, "localVideoView: Received frame on attempt " + attempt + ", format=" + frame.getBuffer().getClass().getSimpleName());
                                            }
                                        });
                                        Log.d(TAG, "Attached localVideoTrack to localVideoView on attempt " + attempt);
                                    } else {
                                        Log.w(TAG, "Cannot attach localVideoTrack: isVideoTrackReady=" + isVideoTrackReady.get() + ", surface valid=" + localVideoView.getHolder().getSurface().isValid());
                                    }
                                } catch (Exception e) {
                                    Log.e(TAG, "Failed to reinitialize localVideoView on attempt " + attempt + ": " + e.getMessage(), e);
                                }

                                // Планируем следующую попытку, если рендеринг не начался
                                if (!isRendering.get()) {
                                    attempt++;
                                    handler.postDelayed(this, renderRetryDelayMs);
                                }
                            });
                        }
                    };

                    // Запускаем первую попытку рендеринга
                    handler.postDelayed(renderRetryRunnable, renderRetryDelayMs);

                    // Инициализация и запуск захвата
                    videoCapturer.initialize(surfaceTextureHelper, GroupCallActivity.this, videoSource.getCapturerObserver());
                    Log.d(TAG, "Initialized VideoCapturer");
                    videoCapturer.startCapture(1280, 720, 30);
                    Log.d(TAG, "Started video capture: 1280x720@30");

                    // Принудительное обновление UI
                    runOnUiThread(() -> {
                        isCameraOn = true;
                        cameraStates.put(currentUserId, true);
                        paintButton(findViewById(R.id.toggle_mode_button), true);
                        videoParticipantsAdapter.setCameraState(currentUserId, true);
                        videoParticipantsAdapter.setVideoTrack(currentUserId, localVideoTrack);
                        toggleCameraButton.setImageResource(R.drawable.ic_videocam_off);
                        toggleCameraButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFFF4444));
                        localVideoView.setVisibility(View.VISIBLE);
                        localNoVideoText.setVisibility(View.GONE);
                        toggleCameraButton.setVisibility(View.GONE);
                                                Log.d(TAG, "UI updated: localVideoView visible, localNoVideoText gone, toggleCameraButton visible");
                    });

                    // Настройка MediaConstraints для согласования параметров
                    MediaConstraints constraints = new MediaConstraints();
                    constraints.mandatory.add(new MediaConstraints.KeyValuePair("maxWidth", "1280"));
                    constraints.mandatory.add(new MediaConstraints.KeyValuePair("maxHeight", "720"));
                    constraints.mandatory.add(new MediaConstraints.KeyValuePair("maxFrameRate", "30"));
                    constraints.mandatory.add(new MediaConstraints.KeyValuePair("minFrameRate", "15"));

                    /* Камера ложится в то же место, что и показ экрана.
                       Прежде здесь всегда заводили новое место под картинку.
                       После показа экрана место у собеседника уже было, и он
                       смотрел в старое, пустое: человек видел себя, а другие
                       его — нет. Теперь кладём в то же место, что и экран. */
                    попытокРаскладки = 0;
                    разложитьКартинкуПоМестам(localVideoTrack);

                    // Отправка сигнала cameraOn
                    for (User user : participants) {
                        String userId = String.valueOf(user.getId());
                        if (!userId.equals(currentUserId)) {
                            sendSignal(createSignalJson("cameraOn", null, userId));
                            Log.d(TAG, "Sent cameraOn signal to userId=" + userId);
                        }
                    }
                    Log.d(TAG, "Camera turned on, notified other participants for userId=" + currentUserId);
                } catch (Exception e) {
                    Log.e(TAG, "Error enabling camera: " + e.getMessage(), e);
                    runOnUiThread(() -> {
                        Toast.makeText(this, "Failed to enable camera: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        localVideoView.setVisibility(View.VISIBLE);
                        localVideoView.clearImage();
                        localNoVideoText.setVisibility(View.VISIBLE);
                        toggleCameraButton.setImageResource(R.drawable.ic_video_call);
                        toggleCameraButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x80FFFFFF));
                        toggleCameraButton.setVisibility(View.GONE);
                                            });
                }
            });
        } else {
            executor.execute(() -> {
                Log.d(TAG, "toggleCamera: Turning off camera");
                приостановитьКамеру();
            });
        }
    }

    /**
     * Перестать снимать, не разбирая связь.
     *
     * Дорожка остаётся на своём месте у каждого соединения — просто по
     * ней ничего не идёт. Собеседникам уходит слово «камеру выключили»,
     * и этого довольно: переписывать связь не нужно, а значит, нечему и
     * застревать при следующем включении.
     */
    private void приостановитьКамеру() {
        synchronized (замокКамеры) {
            isCameraOn = false;
        }
        cameraStates.put(currentUserId, false);
        if (videoCapturer != null) {
            try {
                videoCapturer.stopCapture();
                Log.d(TAG, "Съёмка остановлена, дорожка оставлена на месте");
            } catch (InterruptedException e) {
                Log.e(TAG, "Не вышло остановить съёмку: " + e.getMessage());
            }
        }
        if (localVideoTrack != null && localVideoView != null) {
            try {
                localVideoTrack.removeSink(localVideoView);
            } catch (Exception e) {
                Log.w(TAG, "Своё окно уже отвязано: " + e.getMessage());
            }
        }
        runOnUiThread(() -> {
            paintButton(findViewById(R.id.toggle_mode_button), false);
            videoParticipantsAdapter.setCameraState(currentUserId, false);
            localVideoCard.setVisibility(View.GONE);
            localVideoView.clearImage();
            localNoVideoText.setVisibility(View.VISIBLE);
            toggleCameraButton.setImageResource(R.drawable.ic_video_call);
            toggleCameraButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x80FFFFFF));
            toggleCameraButton.setVisibility(View.GONE);
            localVideoView.requestLayout();
            localVideoView.invalidate();
        });
        for (User user : participants) {
            String userId = String.valueOf(user.getId());
            if (!userId.equals(currentUserId)) {
                sendSignal(createSignalJson("cameraOff", null, userId));
                Log.d(TAG, "Sent cameraOff signal to userId=" + userId);
            }
        }
        Log.d(TAG, "Камера приостановлена для userId=" + currentUserId);
    }

    private int getParticipantPosition(String userId) {
        for (int i = 0; i < participants.size(); i++) {
            if (String.valueOf(participants.get(i).getId()).equals(userId)) {
                return i;
            }
        }
        return -1;
    }

    // Добавляем метод cleanupCamera
    private void cleanupCamera() {
        Log.d(TAG, "cleanupCamera: Starting cleanup for userId=" + currentUserId);
        /*
         * Сперва объявляем, что камеры нет, и лишь потом отпускаем её.
         * Прежде порядок был обратный: дорожку освобождали, а поле ещё
         * хранило на неё указатель и isCameraOn был true. Досылка
         * успевала подхватить отпущенное — на пятом-шестом включении
         * приложение падало, а собеседники переставали получать сигнал,
         * потому что в списке отправителей оставались мёртвые записи.
         */
        VideoTrack отпускаемаяДорожка;
        VideoSource отпускаемыйИсточник;
        synchronized (замокКамеры) {
            isCameraOn = false;
            isVideoTrackReady.set(false);
            отпускаемаяДорожка = localVideoTrack;
            отпускаемыйИсточник = videoSource;
        }
        if (videoCapturer != null) {
            try {
                videoCapturer.stopCapture();
                Log.d(TAG, "Video capturer stopped");
                videoCapturer.dispose();
                Log.d(TAG, "Video capturer disposed");
            } catch (Exception e) {
                Log.e(TAG, "Error stopping video capturer: " + e.getMessage());
            }
            videoCapturer = null;
        }
        if (surfaceTextureHelper != null) {
            surfaceTextureHelper.stopListening();
            surfaceTextureHelper.dispose();
            Log.d(TAG, "SurfaceTextureHelper disposed");
            surfaceTextureHelper = null;
        }
        if (отпускаемаяДорожка != null) {
            for (Map.Entry<String, PeerConnection> entry : peerConnections.entrySet()) {
                String userId = entry.getKey();
                PeerConnection pc = entry.getValue();
                if (pc != null) {
                    RtpSender sender = videoTrackSenders.get(userId);
                    if (sender != null) {
                        pc.removeTrack(sender);
                        Log.d(TAG, "Removed video track sender from PeerConnection for userId=" + userId);
                        videoTrackSenders.remove(userId);
                    } else {
                        Log.w(TAG, "No RtpSender found for userId=" + userId);
                    }
                }
            }
            /*
             * Начисто: отметки об отправителях должны уйти все до одной.
             * Если хоть одна останется, досылка при следующем включении
             * решит, что этому собеседнику картинку уже отправили, и
             * обойдёт его — он увидит нас лишь со второго раза.
             */
            videoTrackSenders.clear();
            if (localVideoView != null) {
                отпускаемаяДорожка.removeSink(localVideoView);
                Log.d(TAG, "Removed video track sink from localVideoView for userId=" + currentUserId);
                runOnUiThread(() -> {
                    localVideoView.clearImage();
                    localVideoView.setVisibility(View.GONE);
                    localNoVideoText.setVisibility(View.VISIBLE);
                    localVideoView.requestLayout();
                    localVideoView.invalidate();
                    Log.d(TAG, "UI updated in cleanupCamera: localVideoView gone, localNoVideoText visible");
                });
            }
            synchronized (замокКамеры) {
                if (localVideoTrack == отпускаемаяДорожка) localVideoTrack = null;
            }
            отпускаемаяДорожка.dispose();
            Log.d(TAG, "Local video track disposed");
        }
        if (отпускаемыйИсточник != null) {
            synchronized (замокКамеры) {
                if (videoSource == отпускаемыйИсточник) videoSource = null;
            }
            отпускаемыйИсточник.dispose();
            Log.d(TAG, "Video source disposed");
        }
        cameraStates.put(currentUserId, false);
        Log.d(TAG, "cleanupCamera: Completed cleanup for userId=" + currentUserId);
    }

    private void saveCall(String status) {
        if (hasSavedCall) {
            Log.d(TAG, "Call already saved, skipping saveCall");
            return;
        }

        OkHttpClient client = com.example.unlimitedpossibilities12.api.AuthToken.httpClient();
        MediaType JSON = MediaType.parse("application/json; charset=utf-8");
        JSONObject callData = new JSONObject();
        // Определяем статус звонка вне блока try
        final String effectiveFinalStatus;
        if (readyUsers.size() == 0 && !isCallStarted) {
            effectiveFinalStatus = isInitiator ? "rejected" : "missed";
        } else {
            effectiveFinalStatus = status;
        }

        try {
            callData.put("caller", String.valueOf(initiatorId)); // Используем "caller" вместо "initiatorId"
            JSONArray participantsArray = new JSONArray();
            for (User user : this.participants) {
                participantsArray.put(String.valueOf(user.getId()));
            }
            callData.put("participants", participantsArray);
            callData.put("direction", isInitiator ? "outgoing" : "incoming");
            callData.put("status", effectiveFinalStatus);
            callData.put("callType", "group");
            // Сколько длился разговор — для списка звонков
            if ("completed".equals(effectiveFinalStatus) && callStartTime > 0) {
                callData.put("durationSeconds",
                        (int) ((System.currentTimeMillis() - callStartTime) / 1000));
            }
            callData.put("timestamp", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date()));
            // Убрано поле "roomId", так как его нет в React
        } catch (JSONException e) {
            Log.e(TAG, "Error creating call JSON: " + e.getMessage());
            runOnUiThread(() -> Toast.makeText(this, "Failed to save call", Toast.LENGTH_SHORT).show());
            return;
        }

        Log.d(TAG, "Group call JSON: " + callData.toString()); // Лог для отладки JSON
        RequestBody body = RequestBody.create(callData.toString(), JSON);
        Request request = new Request.Builder()
                .url("https://unlimitedpossibilities12.org/api/calls?userId=" + currentUserId)
                .post(body)
                .build();

        new Thread(() -> {
            try (okhttp3.Response response = client.newCall(request).execute()) {
                if (response.isSuccessful()) {
                    Log.d(TAG, "Group call saved to server with status: " + effectiveFinalStatus);
                    hasSavedCall = true;
                } else {
                    Log.e(TAG, "Failed to save call, response code: " + response.code() + ", response body: " + (response.body() != null ? response.body().string() : "null"));
                    runOnUiThread(() -> Toast.makeText(this, "Failed to save call", Toast.LENGTH_SHORT).show());
                }
            } catch (IOException e) {
                Log.e(TAG, "Error saving group call: " + e.getMessage());
                runOnUiThread(() -> Toast.makeText(this, "Failed to save call", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    @Override
    protected void onStop() {
        super.onStop();
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    @Override
    protected void onDestroy() {
        com.example.unlimitedpossibilities12.messenger.notife.CallService.setCallInProgress(false);
        com.example.unlimitedpossibilities12.messenger.notife.OngoingCall.clear();
        super.onDestroy();
        if (!isCallEnded) {
            endCall();
        }
        if (isBound) {
            unbindService(connection);
            isBound = false;
        }
        for (Map.Entry<String, SurfaceViewRenderer> entry : videoParticipantsAdapter.getVideoViews().entrySet()) {
            SurfaceViewRenderer videoView = entry.getValue();
            if (videoView != null) {
                try {
                    videoView.release();
                    Log.d(TAG, "Released SurfaceViewRenderer for user " + entry.getKey());
                } catch (Exception e) {
                    Log.e(TAG, "Error releasing SurfaceViewRenderer for user " + entry.getKey() + ": " + e.getMessage());
                }
            }
        }
        if (localVideoView != null) {
            try {
                localVideoView.release();
                Log.d(TAG, "Released localVideoView");
            } catch (Exception e) {
                Log.e(TAG, "Error releasing localVideoView: " + e.getMessage());
            }
            localVideoView = null;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
        }
    }

    /** Запомнить разговор и экран возврата — для полоски поверх приложения. */
    private void rememberOngoingCall(String partner) {
        com.example.unlimitedpossibilities12.messenger.notife.OngoingCall
                .start(GroupCallActivity.class, partner);
    }

    /**
     * «Назад» сворачивает разговор, а не кладёт трубку: экран остаётся жить
     * позади, а сверху едет полоска, по которой в него возвращаются.
     */
    @Override
    public void onBackPressed() {
        // Сначала «назад» сворачивает развёрнутую плитку
        if (videoParticipantsAdapter != null && videoParticipantsAdapter.кторазвёрнут() != null) {
            videoParticipantsAdapter.переключитьРазворот(videoParticipantsAdapter.кторазвёрнут());
            return;
        }
        if (!com.example.unlimitedpossibilities12.messenger.notife.OngoingCall.isActive()) {
            super.onBackPressed();
            return;
        }
        // Разговор продолжается в своей стопке экранов, а она уходит назад
        moveTaskToBack(true);
    }

    // ---------- шапка и управление ----------

    /**
     * Кто на связи: имена собеседников и сколько всего участников.
     *
     * Прежде в заголовке стояло «Group Call with <инициатор>» — то есть для
     * самого звонящего «с собой же». Список звонков рядом в это время
     * показывал правильно: снимки участников и их имена.
     */
    private void updateHeader() {
        StringBuilder names = new StringBuilder();
        int shown = 0;
        for (User user : participants) {
            if (String.valueOf(user.getId()).equals(currentUserId)) continue;
            if (shown == 3) {
                names.append(" +").append(participants.size() - 1 - shown);
                break;
            }
            if (shown > 0) names.append(", ");
            names.append(user.getUsername());
            shown++;
        }
        // Пока собеседники не подтянулись, показываем того, кто позвонил, —
        // но не себя: прежде в заголовке стояло собственное имя
        if (names.length() == 0 && initiatorName != null
                && !initiatorName.equals(getIntent().getStringExtra("currentUserName"))
                && !String.valueOf(initiatorId).equals(currentUserId)) {
            names.append(initiatorName);
        }
        callTitle.setText(names.length() > 0 ? names.toString() : getString(R.string.call_group_connecting));
        int others = Math.max(participants.size(), 1);
        callSubtitle.setText(getString(R.string.call_participants, others));
        updateAvatarsRow();
    }

    /** Снимки участников стопкой, как в списке звонков. */
    private void updateAvatarsRow() {
        LinearLayout row = findViewById(R.id.avatars_container);
        if (row == null) return;
        row.removeAllViews();
        int size = (int) (56 * getResources().getDisplayMetrics().density);
        int overlap = (int) (-14 * getResources().getDisplayMetrics().density);
        int shown = 0;
        for (User user : participants) {
            if (String.valueOf(user.getId()).equals(currentUserId)) continue;
            if (shown == 4) break;
            FrameLayout holder = new FrameLayout(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            if (shown > 0) params.setMarginStart(overlap);
            holder.setLayoutParams(params);

            String name = user.getUsername() != null ? user.getUsername() : "?";
            TextView letter = new TextView(this);
            letter.setLayoutParams(new FrameLayout.LayoutParams(size, size));
            letter.setBackgroundResource(R.drawable.circle_background);
            letter.setBackgroundTintList(android.content.res.ColorStateList.valueOf(colorForName(name)));
            letter.setGravity(android.view.Gravity.CENTER);
            letter.setTextColor(0xFFFFFFFF);
            letter.setTextSize(20);
            letter.setText(name.substring(0, 1).toUpperCase(Locale.getDefault()));
            holder.addView(letter);

            ImageView picture = new ImageView(this);
            picture.setLayoutParams(new FrameLayout.LayoutParams(size, size));
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            holder.addView(picture);
            if (user.getAvatar() != null && !user.getAvatar().isEmpty()) {
                com.bumptech.glide.Glide.with(this)
                        .load("https://unlimitedpossibilities12.org" + user.getAvatar())
                        .circleCrop()
                        .into(picture);
            }
            row.addView(holder);
            shown++;
        }
    }

    private int colorForName(String name) {
        int[] colors = {0xFF6366F1, 0xFF0D9488, 0xFF8B5CF6, 0xFF0EA5E9, 0xFFDB2777, 0xFF475569};
        int hash = 0;
        for (int i = 0; i < name.length(); i++) hash = hash * 31 + name.charAt(i);
        return colors[Math.abs(hash) % colors.length];
    }

    private void toggleMic() {
        micMuted = !micMuted;
        if (localAudioTrack != null) localAudioTrack.setEnabled(!micMuted);
        muteButton.setImageResource(micMuted ? R.drawable.ic_mic_off_offline : R.drawable.ic_mic_white);
        paintButton(muteButton, micMuted);
        announceMicState();
        refreshParticipants();
    }

    /**
     * Сказать остальным, что микрофон выключен или снова включён.
     *
     * Без этого человек на том конце видел собеседника обычным и не понимал,
     * почему тот молчит: про чужой микрофон в групповом звонке не знал никто.
     */
    private void announceMicState() {
        for (User user : participants) {
            String userId = String.valueOf(user.getId());
            if (userId.equals(currentUserId)) continue;
            sendSignal(createSignalJson(micMuted ? "micOff" : "micOn", null, userId));
        }
    }

    private void toggleSpeaker() {
        speakerOn = !speakerOn;
        if (audioManager != null) audioManager.setSpeakerphoneOn(speakerOn);
        speakerButton.setImageResource(speakerOn ? R.drawable.ic_volume_up : R.drawable.ic_volume_off_offline);
        paintButton(speakerButton, speakerOn);
    }

    /** Включённая кнопка — светлая, обычная — тёмная. */
    private void paintButton(ImageView button, boolean active) {
        if (button == null) return;
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(active ? 0xFFE2E8F0 : 0xFF1E293B));
        button.setColorFilter(active ? 0xFF0F172A : 0xFFE2E8F0);
    }

    /** Обновить список участников: кто уже в разговоре, кто говорит. */
    private void refreshParticipants() {
        runOnUiThread(() -> {
            if (participantsAdapter != null) {
                participantsAdapter.updateState(readyUsers, speakingUsers, mutedUsers, currentUserId, micMuted);
            }
            if (videoParticipantsAdapter != null) {
                videoParticipantsAdapter.setJoinedUsers(readyUsers);
                videoParticipantsAdapter.setMutedUsers(mutedUsers);
            }
            updateHeader();
        });
    }

    /**
     * Кто говорит прямо сейчас.
     *
     * Уровень звука берём из статистики WebRTC по каждому соединению. Иначе на
     * экране с четырьмя участниками не понять, чей голос слышен.
     */
    private void startSpeakingWatch() {
        if (speakingHandler != null) return;
        speakingHandler = new Handler(Looper.getMainLooper());
        speakingRunnable = new Runnable() {
            @Override
            public void run() {
                for (Map.Entry<String, PeerConnection> entry : peerConnections.entrySet()) {
                    String userId = entry.getKey();
                    PeerConnection pc = entry.getValue();
                    if (pc == null) continue;
                    try {
                        pc.getStats(report -> {
                            boolean loud = false;
                            for (RTCStats stats : report.getStatsMap().values()) {
                                Object level = stats.getMembers().get("audioLevel");
                                if (level instanceof Number && ((Number) level).doubleValue() > 0.02) {
                                    loud = true;
                                    break;
                                }
                            }
                            boolean changed = loud ? speakingUsers.add(userId) : speakingUsers.remove(userId);
                            if (changed) refreshParticipants();
                        });
                    } catch (Exception e) {
                        Log.w(TAG, "Не получили уровень звука: " + e.getMessage());
                    }
                }
                speakingHandler.postDelayed(this, 900);
            }
        };
        speakingHandler.postDelayed(speakingRunnable, 1500);
    }

    private void stopSpeakingWatch() {
        if (speakingHandler != null && speakingRunnable != null) {
            speakingHandler.removeCallbacks(speakingRunnable);
        }
        speakingHandler = null;
        speakingRunnable = null;
        speakingUsers.clear();
    }
}