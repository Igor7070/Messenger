package com.example.unlimitedpossibilities12.messenger.notife;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.media.MediaPlayer;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.os.Vibrator;
import android.os.VibrationEffect;

import androidx.core.app.NotificationCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.example.unlimitedpossibilities12.R;
import com.example.unlimitedpossibilities12.api.ApiClient;
import com.example.unlimitedpossibilities12.api.ApiService;
import com.example.unlimitedpossibilities12.api.App;
import com.example.unlimitedpossibilities12.api.CallRequest;
import com.example.unlimitedpossibilities12.api.GroupCallRequest;
import com.example.unlimitedpossibilities12.api.User;
import com.example.unlimitedpossibilities12.messenger.GroupCallActivity;
import com.example.unlimitedpossibilities12.messenger.MessengerMainActivity;
import com.example.unlimitedpossibilities12.messenger.PrivateChatActivity;
import com.example.unlimitedpossibilities12.messenger.SecretPrivateChatActivity;
import com.example.unlimitedpossibilities12.messenger.UserProfileActivity;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.text.SimpleDateFormat;
import java.util.Date;

import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.Request;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import ua.naiksoftware.stomp.Stomp;
import ua.naiksoftware.stomp.StompClient;
import ua.naiksoftware.stomp.dto.StompHeader;
import okhttp3.ResponseBody;

public class CallService extends Service {
    private static final String TAG = "CallService";
    private static final int NOTIFICATION_ID = 1;
    private static final String CHANNEL_ID = "CallServiceChannel";

    /** Соединение поднялось — экранам чата пора перечитать клиента. */
    public static final String ACTION_SOCKET_READY = "com.example.unlimitedpossibilities12.SOCKET_READY";

    /**
     * Ссылка на живой сервис — чтобы push знал, доставляются ли сообщения по
     * постоянному соединению. Если да, уведомление показывает сервис, и push
     * своё не рисует: иначе на одно сообщение приходило два уведомления.
     */
    private static volatile CallService activeInstance;

    /** Идёт ли сейчас звонок — тогда сервис не останавливаем. */
    private static volatile boolean callInProgress;
    /** Сервис уничтожен: отложенные задачи должны это видеть. */
    private volatile boolean serviceDestroyed;
    /** Соединение открыто: у STOMP-клиента isConnected() в момент события ещё false. */
    private volatile boolean socketOpen;
    /** Чаты, на которые попросили подписаться до появления соединения. */
    private final java.util.Set<Long> pendingChatSubscriptions =
            java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());

    public static boolean isCallInProgress() { return callInProgress; }

    public static void setCallInProgress(boolean inProgress) {
        callInProgress = inProgress;
        if (!inProgress) {
            // Экран звонка закрывается раньше, чем снимается эта отметка, поэтому
            // к моменту ухода приложения в фон сервис считал звонок активным и
            // оставался работать (зелёный индикатор не гас). Проверяем ещё раз.
            CallService service = activeInstance;
            if (service != null) {
                new Handler(Looper.getMainLooper()).postDelayed(service::stopIfIdleInBackground, 1500);
            }
        }
    }

    /** Звонок закончен и приложение не на экране — соединение держать незачем. */
    private void stopIfIdleInBackground() {
        if (callInProgress || serviceDestroyed) return;
        try {
            if (((App) getApplication()).isAppInForeground()) return;
            if (!com.example.unlimitedpossibilities12.messenger.notife.PushAvailability.isAvailable(this)) return;
            Log.d(TAG, "Звонок завершён, приложение в фоне — возвращаемся ко сну");
            goToSleepForPush();
        } catch (Exception e) {
            Log.w(TAG, "stopIfIdleInBackground: " + e.getMessage());
        }
    }

    /**
     * Уведомление про это событие уже показано? Общая защита для двух каналов:
     * сообщение приходит и по сокету, и push-ом, а уведомление нужно одно.
     */
    private static final java.util.Map<String, Long> recentNotifications = new java.util.concurrent.ConcurrentHashMap<>();

    /** Снять отметку (звонок завершился — следующий должен проходить сразу). */
    public static void clearNotified(String key) {
        recentNotifications.remove(key);
    }

    public static boolean markNotified(String key, long windowMs) {
        long now = System.currentTimeMillis();
        recentNotifications.entrySet().removeIf(e -> now - e.getValue() > 120000);
        Long last = recentNotifications.get(key);
        if (last != null && now - last < windowMs) return false; // уже показывали
        recentNotifications.put(key, now);
        return true;
    }

    public static boolean isSocketDelivering() {
        CallService s = activeInstance;
        return s != null && s.stompClient != null && s.stompClient.isConnected();
    }
    private static final String ACTION_SHOW_CALL_DIALOG = "com.example.unlimitedpossibilities12.SHOW_CALL_DIALOG";
    private static final String ACTION_NEW_MESSAGE = "com.example.unlimitedpossibilities12.NEW_MESSAGE";
    /** Звонок убрали из переписки — и у нас, и у собеседника. */
    public static final String ACTION_CALL_REMOVED = "com.example.unlimitedpossibilities12.CALL_REMOVED";
    private static final String ACTION_NEW_NOTIFICATION = "com.example.unlimitedpossibilities12.NEW_NOTIFICATION";
    private static final int MAX_RECONNECT_DELAY_MS = 30000;
    private StompClient stompClient;
    private ApiService apiService;
    private int currentUserId = -1;
    private MediaPlayer callMediaPlayer;
    private MediaPlayer notificationMediaPlayer;
    private final IBinder binder = new LocalBinder();
    private final Set<Long> subscribedChatIds = new HashSet<>();
    private final List<Disposable> messageSubscriptions = new ArrayList<>();
    private Disposable typingSubscription;  // Отдельная подписка на typing, чтобы можно было отписаться
    private boolean isReconnecting = false;
    private boolean isCallSoundPlaying = false;
    private boolean hasSentAcceptCall = false;
    private int reconnectAttempt = 0;
    private Handler heartbeatHandler;
    private Runnable heartbeatRunnable;

    public class LocalBinder extends Binder {
        public CallService getService() {
            return CallService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        Log.d(TAG, "CallService onCreate");
        apiService = ApiClient.getApiService();
        currentUserId = getSharedPreferences("prefs", MODE_PRIVATE).getInt("userId", -1);
        if (currentUserId != -1) {
            setupWebSocket();
            startHeartbeat();
            sendOnlineStatus();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (checkSelfPermission("android.permission.MANAGE_OWN_CALLS") == PackageManager.PERMISSION_GRANTED) {
                startForeground(NOTIFICATION_ID, createNotification(IDLE_TEXT), ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL);
                Log.d(TAG, "Foreground Service started with phoneCall type");
            } else {
                Log.e(TAG, "MANAGE_OWN_CALLS permission not granted, stopping service");
                stopSelf();
            }
        } else {
            startForeground(NOTIFICATION_ID, createNotification(IDLE_TEXT));
        }
    }

    /** Спит ли служба: приложение закрыто, доставку ведут push. */
    private boolean sleeping = false;

    /**
     * Уход в сон, пока приложение закрыто.
     *
     * Одного stopSelf мало: экраны остаются привязанными к службе, пока система
     * их не уничтожит, и служба живёт дальше — вместе со своим уведомлением в
     * строке состояния. Поэтому сами рвём соединение, снимаем уведомление и
     * уходим с переднего плана; разбудит нас push о звонке или сообщении.
     */
    private void goToSleepForPush() {
        Log.d(TAG, "Засыпаем — доставку берут push");
        sleeping = true;
        sendOfflineStatus();
        stopHeartbeat();
        releaseSocket();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(NOTIFICATION_ID);
        stopSelf();
    }

    /** Возвращаемся к работе: снова на переднем плане и на связи. */
    private void wakeFromSleep() {
        Log.d(TAG, "Просыпаемся — поднимаем соединение");
        sleeping = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, createNotification(IDLE_TEXT),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL);
        } else {
            startForeground(NOTIFICATION_ID, createNotification(IDLE_TEXT));
        }
        currentUserId = getSharedPreferences("prefs", MODE_PRIVATE).getInt("userId", -1);
        if (currentUserId != -1 && stompClient == null) {
            setupWebSocket();
            startHeartbeat();
            sendOnlineStatus();
        }
    }

    /** Закрыть соединение и все подписки, не трогая саму службу. */
    private void releaseSocket() {
        try {
            for (Disposable subscription : messageSubscriptions) {
                subscription.dispose();
            }
            messageSubscriptions.clear();
            subscribedChatIds.clear();
            if (typingSubscription != null && !typingSubscription.isDisposed()) {
                typingSubscription.dispose();
                typingSubscription = null;
            }
            if (stompClient != null) {
                stompClient.disconnect();
                stompClient = null;
            }
        } catch (Exception e) {
            Log.w(TAG, "Не удалось закрыть соединение: " + e.getMessage());
        }
    }

    /**
     * Сказать о себе, когда связь и впрямь готова.
     *
     * В миг события OPENED клиент ещё не считает себя подключённым, и отправка
     * уходит в ветку «не подключены», а та зовёт пересборку соединения — выходил
     * бесконечный круг: открылись, не смогли сказать, порвали, открылись снова.
     * Поэтому ждём полсекунды и проверяем сами, не трогая пересборку.
     */
    private void объявитьсяПослеСвязи() {
        if (currentUserId == -1) return;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (stompClient != null && stompClient.isConnected() && currentUserId != -1) {
                sendOnlineStatus();
                startHeartbeat();
            }
        }, 700);
    }

    private void startHeartbeat() {
        if (heartbeatHandler == null) {
            heartbeatHandler = new Handler(Looper.getMainLooper());
            heartbeatRunnable = new Runnable() {
                @Override
                public void run() {
                    if (currentUserId != -1) { // Убрана проверка isAppInForeground()
                        sendHeartbeat();
                    }
                    heartbeatHandler.postDelayed(this, 10000);
                }
            };
            heartbeatHandler.post(heartbeatRunnable);
        }
    }

    private void stopHeartbeat() {
        if (heartbeatHandler != null && heartbeatRunnable != null) {
            heartbeatHandler.removeCallbacks(heartbeatRunnable);
            heartbeatHandler = null;
            heartbeatRunnable = null;
        }
    }

    private void sendHeartbeat() {
        if (stompClient != null && stompClient.isConnected()) {
            try {
                JSONObject heartbeat = new JSONObject();
                heartbeat.put("userId", currentUserId);
                stompClient.send("/app/heartbeat", heartbeat.toString())
                        .subscribeOn(Schedulers.io())
                        .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                        .subscribe(
                                () -> Log.d(TAG, "Heartbeat sent for userId: " + currentUserId),
                                throwable -> {
                                    Log.e(TAG, "Error sending heartbeat: " + throwable.getMessage());
                                    cleanupAndReconnect();
                                }
                        );
            } catch (Exception e) {
                Log.e(TAG, "Error creating heartbeat JSON: " + e.getMessage());
                cleanupAndReconnect();
            }
        } else {
            Log.w(TAG, "STOMP client not connected, cannot send heartbeat for userId: " + currentUserId);
            cleanupAndReconnect();
        }
    }

    public void sendOnlineStatus() {
        if (stompClient != null && stompClient.isConnected()) {
            try {
                JSONObject onlineMessage = new JSONObject();
                onlineMessage.put("userId", currentUserId);
                stompClient.send("/app/setOnline", onlineMessage.toString())
                        .subscribeOn(Schedulers.io())
                        .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                        .subscribe(
                                () -> Log.d(TAG, "Online status sent for userId: " + currentUserId),
                                throwable -> {
                                    Log.e(TAG, "Error sending online status: " + throwable.getMessage());
                                    cleanupAndReconnect();
                                }
                        );
            } catch (Exception e) {
                Log.e(TAG, "Error creating online status JSON: " + e.getMessage());
                cleanupAndReconnect();
            }
        } else {
            Log.w(TAG, "STOMP client not connected, cannot send online status for userId: " + currentUserId);
            cleanupAndReconnect();
        }
    }

    public void sendOfflineStatus() {
        if (stompClient != null && stompClient.isConnected()) {
            try {
                JSONObject offlineMessage = new JSONObject();
                offlineMessage.put("userId", currentUserId);
                stompClient.send("/app/setOffline", offlineMessage.toString())
                        .subscribeOn(Schedulers.io())
                        .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                        .subscribe(
                                () -> Log.d(TAG, "Offline status sent for userId: " + currentUserId),
                                throwable -> {
                                    Log.e(TAG, "Error sending offline status: " + throwable.getMessage());
                                    cleanupAndReconnect();
                                }
                        );
            } catch (Exception e) {
                Log.e(TAG, "Error creating offline status JSON: " + e.getMessage());
                cleanupAndReconnect();
            }
        } else {
            Log.w(TAG, "STOMP client not connected, cannot send offline status for userId: " + currentUserId);
            cleanupAndReconnect();
        }
    }

    private void subscribeToUserStatus() {
        String topic = "/topic/users/status";
        Log.d(TAG, "Subscribing to user status topic: " + topic);
        Disposable subscription = stompClient.topic(topic)
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            String payload = message.getPayload();
                            try {
                                JSONObject json = new JSONObject(payload);
                                long userId = json.getLong("userId");
                                boolean online = json.getBoolean("online");
                                Intent intent = new Intent("com.example.unlimitedpossibilities12.USER_STATUS");
                                intent.putExtra("userId", userId);
                                intent.putExtra("online", online);
                                LocalBroadcastManager.getInstance(CallService.this).sendBroadcast(intent);
                                Log.d(TAG, "Broadcast sent for userId: " + userId + ", online: " + online);
                            } catch (Exception e) {
                                Log.e(TAG, "Error parsing user status: " + e.getMessage());
                            }
                        },
                        throwable -> {
                            Log.e(TAG, "User status subscription error: " + throwable.getMessage());
                            cleanupAndReconnect();
                        }
                );
        messageSubscriptions.add(subscription);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String extraAction = intent.getStringExtra("action");
            String action = intent.getAction();
            Log.d(TAG, "onStartCommand with action: " + action + ", extraAction: " + extraAction);

            // Служба могла заснуть, пока приложение было закрыто. Экраны остаются
            // привязанными к ней, поэтому onCreate второй раз не позовут — будим
            // её здесь сами, иначе не будет ни уведомления, ни соединения.
            if (sleeping && !"APP_BACKGROUND_STOP".equals(extraAction)) {
                wakeFromSleep();
            }

            if ("UPDATE_USER".equals(extraAction)) {
                int newUserId = getSharedPreferences("prefs", MODE_PRIVATE).getInt("userId", -1);
                if (newUserId != -1 && newUserId != currentUserId) {
                    Log.d(TAG, "Updating userId from " + currentUserId + " to " + newUserId);
                    currentUserId = newUserId;
                    cleanupAndReconnect();
                } else {
                    Log.w(TAG, "Invalid or unchanged userId for UPDATE_USER: " + newUserId);
                }
            } else if ("LOGIN_USER".equals(extraAction)) {
                Log.d(TAG, "Processing LOGIN_USER for userId: " + currentUserId);
                startHeartbeat();
                sendOnlineStatus();
            } else if ("LOGOUT_USER".equals(extraAction)) {
                Log.d(TAG, "Processing LOGOUT_USER for userId: " + currentUserId);
                currentUserId = -1;
                stopHeartbeat();
                sendOfflineStatus();
                stopSelf();
            } else if ("REJECT_CALL".equals(extraAction)) {
                String roomId = intent.getStringExtra("roomId");
                CallRequest callRequest = (CallRequest) intent.getSerializableExtra("callRequest");
                GroupCallRequest groupCallRequest = (GroupCallRequest) intent.getSerializableExtra("groupCallRequest");
                if (roomId != null) {
                    stopCallSound();
                    sendSignal("rejectCall", roomId);
                    saveRejectedCall(callRequest, groupCallRequest); // Добавляем вызов
                    // Звонок, отклонённый из уведомления, не открывает экран разговора,
                    // и отметку «идёт звонок» снять было некому: служба оставалась
                    // в строке состояния до следующего запуска приложения
                    setCallInProgress(false);
                    Log.d(TAG, "Received REJECT_CALL command for roomId: " + roomId);
                } else {
                    Log.e(TAG, "roomId is null for REJECT_CALL");
                }
            } else if ("ACCEPT_CALL".equals(extraAction)) {
                String roomId = intent.getStringExtra("roomId");
                if (roomId != null) {
                    stopCallSound();
                    sendSignal("acceptCall", roomId);
                    Log.d(TAG, "Received ACCEPT_CALL command for roomId: " + roomId);
                } else {
                    Log.e(TAG, "roomId is null for ACCEPT_CALL");
                }
            } else if ("APP_BACKGROUND_STOP".equals(extraAction)) {
                // Ушли в фон и push работают: отдаём доставку им, соединение гасим
                if (!callInProgress) {
                    goToSleepForPush();
                } else {
                    Log.d(TAG, "Идёт звонок — сервис не останавливаем");
                }
            } else if ("PUSH_INCOMING_GROUP_CALL".equals(extraAction)) {
                // Групповой вызов, пришедший push-ом (приложение было закрыто)
                GroupCallRequest pushGroup = new GroupCallRequest();
                pushGroup.setInitiatorId(intent.getStringExtra("callerId"));
                pushGroup.setInitiatorName(intent.getStringExtra("callerName"));
                pushGroup.setRoomId(intent.getStringExtra("roomId"));
                pushGroup.setType("group");
                String ids = intent.getStringExtra("recipientIds");
                if (ids != null && !ids.isEmpty()) {
                    pushGroup.setRecipientIds(new java.util.ArrayList<>(java.util.Arrays.asList(ids.split(","))));
                }
                callInProgress = true;
                Log.d(TAG, "Групповой вызов из push: roomId=" + pushGroup.getRoomId());
                handleIncomingGroupCall(pushGroup);
            } else if ("PUSH_INCOMING_CALL".equals(extraAction)) {
                // Разбудили push-ом о входящем звонке: соединение уже поднимается
                // в onCreate, а экран вызова показываем сразу, не дожидаясь его
                CallRequest pushCall = new CallRequest();
                pushCall.setCallerId(intent.getIntExtra("callerId", -1));
                pushCall.setRoomId(intent.getStringExtra("roomId"));
                pushCall.setType(intent.getStringExtra("callType"));
                // Имя и снимок приходят в push: без них на экране была одна буква
                pushCall.setCallerName(intent.getStringExtra("callerName"));
                pushCall.setCallerAvatar(intent.getStringExtra("callerAvatar"));
                callInProgress = true;
                Log.d(TAG, "Входящий звонок из push: roomId=" + pushCall.getRoomId());
                handleIncomingCall(pushCall);
            } else if ("STOP_CALL_SOUND".equals(action)) {
                stopCallSound();
                Log.d(TAG, "Received STOP_CALL_SOUND command");
            } else if ("SUBSCRIBE_CHAT".equals(extraAction)) {
                long chatId = intent.getLongExtra("chatId", -1);
                if (chatId != -1) {
                    // ────────────────────────────────────────────────
                    // ИЗМЕНЕНО: отписываемся от предыдущей typing-подписки (если была)
                    if (typingSubscription != null && !typingSubscription.isDisposed()) {
                        typingSubscription.dispose();
                        typingSubscription = null;
                        Log.d(TAG, "Отписка от старой typing-подписки перед сменой чата");
                    }
                    // ────────────────────────────────────────────────
                    subscribeToChatMessages(chatId);
                    subscribeToTyping(chatId); // Явно подписываемся на typing для нового чата
                    Log.d(TAG, "Received SUBSCRIBE_CHAT command for chatId: " + chatId);
                } else {
                    Log.e(TAG, "chatId is invalid for SUBSCRIBE_CHAT");
                }
            } else if ("com.example.unlimitedpossibilities12.APP_FOREGROUND".equals(action)) {
                sendOnlineStatus();
                startHeartbeat();   // в сон уходили — часы гасли
                Log.d(TAG, "App moved to foreground, online status sent");
            } else if ("com.example.unlimitedpossibilities12.APP_BACKGROUND".equals(action)) {
                sendOfflineStatus();
                Log.d(TAG, "App moved to background, offline status sent");
            } else {
                Log.w(TAG, "Unhandled intent action: " + action + ", extraAction: " + extraAction);
            }
        } else {
            Log.w(TAG, "Received null intent in onStartCommand");
        }
        return START_STICKY;
    }

    private void cleanupAndReconnect() {
        if (isReconnecting) {
            Log.d(TAG, "Reconnect already in progress, skipping");
            return;
        }
        isReconnecting = true;
        try {
            if (stompClient != null) {
                for (Disposable subscription : messageSubscriptions) {
                    subscription.dispose();
                }
                messageSubscriptions.clear();
                if (typingSubscription != null && !typingSubscription.isDisposed()) {
                    typingSubscription.dispose();
                    typingSubscription = null;
                    Log.d(TAG, "Typing subscription disposed during cleanup");
                }
                subscribedChatIds.clear();
                stompClient.disconnect();
                stompClient = null;
                Log.d(TAG, "Disconnected old WebSocket for userId: " + currentUserId);
            }
            long delay = Math.min(1000 * (1L << reconnectAttempt), MAX_RECONNECT_DELAY_MS);
            Log.d(TAG, "Scheduling reconnect attempt #" + reconnectAttempt + " with delay " + delay + "ms");
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                // Сервис могли остановить (ушли в фон, доставку взяли push) —
                // тогда переподключаться нельзя: «осиротевшее» соединение
                // продолжало жить и показывало вторые уведомления.
                if (serviceDestroyed) {
                    Log.d(TAG, "Сервис остановлен — переподключение отменено");
                    return;
                }
                setupWebSocket();
                isReconnecting = false;
                reconnectAttempt++;
            }, delay);
        } catch (Exception e) {
            Log.e(TAG, "Error during cleanup and reconnect: " + e.getMessage());
            isReconnecting = false;
        }
    }

    private Notification createNotification(String content) {
        createNotificationChannel();
        Intent notificationIntent = new Intent(this, MessengerMainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("UP12 Messenger")
                .setContentText(content)
                .setSmallIcon(R.drawable.ic_stat_up12)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();
    }

    // ---------- уведомление во время разговора ----------

    /**
     * Пока идёт звонок, уведомление службы показывает сам звонок: имя
     * собеседника и кнопки. Прежде рядом висели два уведомления — служебное
     * «Call Service Running» и отдельное про звонок.
     */
    public static final String ACTION_CALL_MUTE = "com.example.unlimitedpossibilities12.CALL_MUTE";
    public static final String ACTION_CALL_HANGUP = "com.example.unlimitedpossibilities12.CALL_HANGUP";

    private static final String IDLE_TEXT = "Connected — ready for calls";

    /** Показать идущий звонок в уведомлении службы. */
    public static void showOngoingCall(android.content.Context context, String partnerName,
                                       boolean muted, Class<?> callScreen) {
        android.app.NotificationManager manager =
                (android.app.NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;

        CallService service = activeInstance;
        if (service != null) service.createNotificationChannel();

        Intent open = new Intent(context, callScreen);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent openCall = PendingIntent.getActivity(context, 201, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent mute = PendingIntent.getBroadcast(context, 202,
                new Intent(ACTION_CALL_MUTE).setPackage(context.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent hangup = PendingIntent.getBroadcast(context, 203,
                new Intent(ACTION_CALL_HANGUP).setPackage(context.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(partnerName != null && !partnerName.isEmpty() ? partnerName : "Call")
                .setContentText(muted
                        ? context.getString(R.string.call_muted_note)
                        : context.getString(R.string.call_back_to_call))
                .setSmallIcon(android.R.drawable.stat_sys_phone_call)
                .setContentIntent(openCall)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(muted ? R.drawable.ic_mic_off_offline : R.drawable.ic_mic_white,
                        context.getString(muted ? R.string.call_unmute : R.string.call_mute), mute)
                .addAction(R.drawable.ic_call_end_down, context.getString(R.string.call_end), hangup)
                .build();

        manager.notify(NOTIFICATION_ID, notification);
    }

    /** Звонок кончился — уведомление службы возвращается к спокойному виду. */
    public static void showIdleNotification(android.content.Context context) {
        CallService service = activeInstance;
        android.app.NotificationManager manager =
                (android.app.NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
        if (service == null || manager == null) return;
        manager.notify(NOTIFICATION_ID, service.createNotification(IDLE_TEXT));
    }

    /** Отдельный канал для входящих: служебный был тихим, и звонок уезжал в «без звука». */
    private static final String INCOMING_CHANNEL_ID = "IncomingCallsChannel";
    /**
     * Канал сообщений. Прежде уведомления о письмах шли по каналу самой
     * службы, а он беззвучный — иначе постоянная служба пищала бы при
     * каждом запуске. Из-за этого сообщение падало в «Уведомления без
     * звука»: ни звука, ни всплывающей подсказки. Тот же канал, что у
     * push-уведомлений, чтобы настройки у них были общие.
     */
    private static final String MESSAGES_CHANNEL_ID = "MessagesChannel";

    private void createIncomingCallChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(INCOMING_CHANNEL_ID, "Incoming calls",
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("A call is ringing right now");
            // Мелодию и дрожание даёт сам звонок, иначе будет звучать дважды
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private void createMessagesChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(MESSAGES_CHANNEL_ID, "Messages",
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("New messages");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Call Service",
                    NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(channel);
        }
    }

    private void setupWebSocket() {
        if (serviceDestroyed) {
            Log.d(TAG, "Сервис остановлен — соединение не поднимаем");
            return;
        }
        if (stompClient != null && stompClient.isConnected()) {
            Log.d(TAG, "WebSocket already connected for userId: " + currentUserId);
            return;
        }
        Log.d(TAG, "Setting up WebSocket for userId: " + currentUserId);
        stompClient = Stomp.over(Stomp.ConnectionProvider.OKHTTP, "wss://unlimitedpossibilities12.org/ws/websocket");
        List<StompHeader> headers = new ArrayList<>();
        headers.add(new StompHeader("accept-version", "1.1,1.0"));
        headers.add(new StompHeader("heart-beat", "10000,10000"));
        if (com.example.unlimitedpossibilities12.api.AuthToken.bearer() != null) {
            headers.add(new StompHeader("Authorization", com.example.unlimitedpossibilities12.api.AuthToken.bearer()));
        }

        stompClient.withClientHeartbeat(10000).withServerHeartbeat(10000);

        stompClient.lifecycle()
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(lifecycleEvent -> {
                    switch (lifecycleEvent.getType()) {
                        case OPENED:
                            Log.d(TAG, "STOMP connection opened for user: " + currentUserId);
                            socketOpen = true;
                            reconnectAttempt = 0;
                            /*
                             * Объявляемся заново на каждом поднятии связи.
                             *
                             * Сервер считает человека в сети, пока живо его
                             * соединение. После обрыва соединение другое, и
                             * пока мы о себе не напомним, нас числят ушедшими.
                             * Прежде отметки слал только завод службы и
                             * переход приложения на передний план: после
                             * переподключения (а оно бывает и при каждой
                             * выкатке сервера) телефон оставался «offline»,
                             * хотя переписка открыта. Заодно поднимаем
                             * сердцебиение: оно гасло при уходе в сон и
                             * обратно само не включалось.
                             */
                            объявитьсяПослеСвязи();

                            // Переподписка после обрыва.
                            //
                            // Прежде этот перебор ничего не делал: подписка
                            // первым же делом выходит с «уже подписан», а
                            // отметки от старого соединения оставались на
                            // месте. Связь восстанавливалась, но события чата
                            // больше не приходили — сообщение было видно в
                            // браузере и не появлялось на телефоне, удаление
                            // тоже не доезжало. Поэтому сначала забываем
                            // старые подписки, потом подписываемся заново.
                            //
                            // И делаем это ДО новых подписок, а не после:
                            // иначе перебор сбрасывал только что созданные
                            // подписки на звонки и уведомления — связь жива,
                            // а сообщение о новом письме до телефона уже не
                            // доходило, и push молчал, полагаясь на неё.
                            java.util.Set<Long> toRestore = new HashSet<>(subscribedChatIds);
                            toRestore.addAll(pendingChatSubscriptions);
                            pendingChatSubscriptions.clear();
                            for (Disposable old : messageSubscriptions) {
                                if (old != null && !old.isDisposed()) old.dispose();
                            }
                            messageSubscriptions.clear();
                            subscribedChatIds.clear();

                            /*
                             * Подписку на состояния людей заводим здесь, а не
                             * в начале обработчика.
                             *
                             * Прежде она создавалась первой строкой — и тут же
                             * погибала: перебор ниже сбрасывает все подписки
                             * разом, а она попадает в тот же список. Выходило,
                             * что телефон не слышал ни одной вести о том, кто
                             * вошёл и кто ушёл: зелёная точка показывала лишь
                             * то, что пришло вместе с перепиской при открытии,
                             * и больше не менялась.
                             */
                            subscribeToUserStatus();
                            subscribeToCalls();
                            subscribeToRemovedCalls();
                            subscribeToGroupCalls();
                            subscribeToNotifications();
                            for (Long chatId : toRestore) {
                                subscribeToChatMessages(chatId);
                                subscribeToTyping(chatId);
                            }
                            // Экран чата мог открыться раньше соединения и держит
                            // пустого клиента — сообщаем, что можно переподключиться
                            LocalBroadcastManager.getInstance(CallService.this)
                                    .sendBroadcast(new Intent(ACTION_SOCKET_READY));
                            break;
                        case ERROR:
                            Log.e(TAG, "STOMP connection error: " + lifecycleEvent.getException().getMessage());
                            if (!isReconnecting) {
                                cleanupAndReconnect();
                            }
                            break;
                        case CLOSED:
                            socketOpen = false;
                            Log.d(TAG, "STOMP connection closed");
                            if (!isReconnecting) {
                                cleanupAndReconnect();
                            }
                            break;
                    }
                }, throwable -> {
                    Log.e(TAG, "Lifecycle error: " + throwable.getMessage());
                    if (!isReconnecting) {
                        cleanupAndReconnect();
                    }
                });

        stompClient.connect(headers);
        Log.d(TAG, "Initiated WebSocket connection");
    }

    /**
     * Убранные звонки: сервер шлёт сюда номер записи, которой больше нет.
     *
     * Тема отдельная от вызовов: по «/topic/calls/{id}» приходят входящие
     * звонки, и весть об удалении там разбиралась бы как вызов.
     */
    private void subscribeToRemovedCalls() {
        String topic = "/topic/calls/" + currentUserId + "/removed";
        Log.d(TAG, "Subscribing to topic: " + topic);
        Disposable subscription = stompClient.topic(topic)
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            try {
                                JSONObject json = new JSONObject(message.getPayload());
                                long номер = json.optLong("removedCallId", 0);
                                if (номер <= 0) return;
                                Intent intent = new Intent(ACTION_CALL_REMOVED);
                                intent.putExtra("callId", номер);
                                LocalBroadcastManager.getInstance(CallService.this).sendBroadcast(intent);
                            } catch (Exception e) {
                                Log.w(TAG, "Весть об убранном звонке не разобрана: " + e.getMessage());
                            }
                        },
                        throwable -> Log.e(TAG, "Removed-calls subscription error: " + throwable.getMessage())
                );
        messageSubscriptions.add(subscription);
    }

    private void subscribeToCalls() {
        String topic = "/topic/calls/" + currentUserId;
        Log.d(TAG, "Subscribing to topic: " + topic);
        Disposable subscription = stompClient.topic(topic)
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            String payload = message.getPayload();
                            Log.d(TAG, "Received call notification: " + payload);
                            try {
                                JSONObject json = new JSONObject(payload);
                                String type = json.optString("type", "voice");
                                if ("endCall".equals(type)) {
                                    String roomId = json.getString("roomId");
                                    clearNotified("call:" + roomId); // следующий звонок не считается повтором
                                    Log.d(TAG, "Received endCall signal for roomId: " + roomId);
                                    Intent intent = new Intent("com.example.unlimitedpossibilities12.END_CALL");
                                    intent.putExtra("roomId", roomId);
                                    LocalBroadcastManager.getInstance(getApplicationContext()).sendBroadcast(intent);
                                    Log.d(TAG, "Sent END_CALL broadcast for roomId: " + roomId);
                                    stopCallSound();
                                    hasSentAcceptCall = false;
                                    // Разговор не начался, а звонящий отбился — отметку
                                    // снимаем здесь, иначе служба считала бы звонок живым
                                    setCallInProgress(false);
                                    if (!isAppInForeground()) {
                                        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                                        manager.cancelAll();
                                        Log.d(TAG, "Cancelled call notification for roomId: " + roomId);
                                    }
                                } else if ("voice".equals(type) || "video".equals(type) || "translate".equals(type) || "voice_secure".equals(type)) {
                                    Log.d(TAG, "Call type received: " + type);
                                    CallRequest callRequest = new CallRequest();
                                    callRequest.setCallerId(json.getInt("callerId"));
                                    callRequest.setRoomId(json.getString("roomId"));
                                    callRequest.setType(type);
                                    handleIncomingCall(callRequest);
                                } else {
                                    Log.w(TAG, "Unknown call message type: " + type);
                                }
                            } catch (Exception e) {
                                Log.e(TAG, "Error parsing call notification: " + e.getMessage());
                            }
                        },
                        throwable -> {
                            Log.e(TAG, "Call subscription error: " + throwable.getMessage());
                            cleanupAndReconnect();
                        }
                );
        messageSubscriptions.add(subscription);
        Log.d(TAG, "Added call subscription, messageSubscriptions size: " + messageSubscriptions.size());
    }

    private void subscribeToGroupCalls() {
        String topic = "/topic/groupCalls/" + currentUserId;
        Log.d(TAG, "Subscribing to group calls topic: " + topic);
        Disposable subscription = stompClient.topic(topic)
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            String payload = message.getPayload();
                            Log.d(TAG, "Received group call notification: " + payload);
                            try {
                                JSONObject json = new JSONObject(payload);
                                String type = json.optString("type", "group");
                                if ("group".equals(type)) {
                                    GroupCallRequest groupCallRequest = new GroupCallRequest();
                                    groupCallRequest.setType("group");
                                    groupCallRequest.setInitiatorId(json.getString("initiatorId"));
                                    groupCallRequest.setRoomId(json.getString("roomId"));
                                    groupCallRequest.setInitiatorName(json.getString("initiatorName"));
                                    JSONArray recipientIds = json.getJSONArray("recipientIds");
                                    List<String> participantIds = new ArrayList<>();
                                    for (int i = 0; i < recipientIds.length(); i++) {
                                        participantIds.add(recipientIds.getString(i));
                                    }
                                    groupCallRequest.setRecipientIds(participantIds);
                                    handleIncomingGroupCall(groupCallRequest);
                                } else {
                                    Log.w(TAG, "Unknown group call message type: " + type);
                                }
                            } catch (Exception e) {
                                Log.e(TAG, "Error parsing group call notification: " + e.getMessage());
                            }
                        },
                        throwable -> {
                            Log.e(TAG, "Group call subscription error: " + throwable.getMessage());
                            cleanupAndReconnect();
                        }
                );
        messageSubscriptions.add(subscription);
        Log.d(TAG, "Added group call subscription, messageSubscriptions size: " + messageSubscriptions.size());
    }

    private void subscribeToNotifications() {
        String topic = "/topic/notifications/" + currentUserId;
        Log.d(TAG, "Subscribing to notification topic: " + topic);
        Disposable subscription = stompClient.topic(topic)
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            String notification = message.getPayload();
                            Log.d(TAG, "Received notification on topic " + topic + ": " + notification);
                            Pattern pattern = Pattern.compile("\\(chatId: (\\d+)\\)");
                            Matcher matcher = pattern.matcher(notification);
                            long chatId = -1;
                            if (matcher.find()) {
                                try {
                                    chatId = Long.parseLong(matcher.group(1));
                                } catch (NumberFormatException e) {
                                    Log.e(TAG, "Error parsing chatId from notification: " + e.getMessage());
                                }
                            }
                            if (chatId != -1) {
                                if (!isUserInChat(chatId)) {
                                    Intent broadcastIntent = new Intent(ACTION_NEW_NOTIFICATION);
                                    broadcastIntent.putExtra("notification", notification);
                                    LocalBroadcastManager.getInstance(CallService.this).sendBroadcast(broadcastIntent);
                                    Log.d(TAG, "Sent ACTION_NEW_NOTIFICATION broadcast for chatId=" + chatId);
                                    showMessageNotification(notification, chatId);
                                } else {
                                    Log.d(TAG, "User is in chatId=" + chatId + ", skipping notification");
                                }
                            } else {
                                Log.w(TAG, "No valid chatId found in notification: " + notification);
                            }
                        },
                        throwable -> {
                            Log.e(TAG, "Notification subscription error: " + throwable.getMessage());
                            cleanupAndReconnect();
                        }
                );
        messageSubscriptions.add(subscription);
        Log.d(TAG, "Added notification subscription, messageSubscriptions size: " + messageSubscriptions.size());
    }

    private boolean isUserInChat(long chatId) {
        if (!isAppInForeground()) {
            return false;
        }
        Activity currentActivity = ((App) getApplication()).getCurrentActivity();
        // Секретный чат — тоже чат: раньше проверялся только PrivateChatActivity,
        // и уведомление всплывало, даже когда пользователь сидел в этом же
        // секретном чате.
        if (currentActivity instanceof PrivateChatActivity
                || currentActivity instanceof SecretPrivateChatActivity) {
            Intent intent = currentActivity.getIntent();
            long currentChatId = intent.getLongExtra("chatId", -1);
            return currentChatId == chatId;
        }
        return false;
    }

    /** Маркер, который сервер добавляет в уведомление для секретных чатов. */
    private static final String SECRET_MARKER = "[secret]";

    private boolean isSecretChatNotification(String notificationText) {
        return notificationText != null && notificationText.contains(SECRET_MARKER);
    }

    private void showMessageNotification(String notificationText, long chatId) {
        apiService.checkChatExists(currentUserId, chatId).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(Call<ResponseBody> call, Response<ResponseBody> response) {
                try {
                    if (response.isSuccessful() && response.body() != null) {
                        String responseString = response.body().string();
                        if ("Chat exists in user's private chats".equals(responseString)) {
                            showNotification(notificationText, chatId);
                        } else {
                            addChatAndShowNotification(notificationText, chatId);
                        }
                    } else {
                        Log.w(TAG, "Chat does not exist for user: " + currentUserId + ", chatId: " + chatId + ", HTTP " + response.code());
                        addChatAndShowNotification(notificationText, chatId);
                    }
                } catch (IOException e) {
                    Log.e(TAG, "Error reading check chat response: " + e.getMessage());
                }
            }

            @Override
            public void onFailure(Call<ResponseBody> call, Throwable t) {
                Log.e(TAG, "Error checking chat existence: " + t.getMessage());
                addChatAndShowNotification(notificationText, chatId);
            }
        });
    }

    private void addChatAndShowNotification(String notificationText, long chatId) {
        apiService.addChatToUser(currentUserId, chatId).enqueue(new Callback<Void>() {
            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {
                if (response.isSuccessful()) {
                    Log.d(TAG, "Chat " + chatId + " added to user " + currentUserId);
                    showNotification(notificationText, chatId);
                    subscribeToChatMessages(chatId);
                } else {
                    Log.e(TAG, "Failed to add chat to user: HTTP " + response.code());
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                Log.e(TAG, "Error adding chat: " + t.getMessage());
            }
        });
    }

    /**
     * Сервер присылает уведомление одной строкой:
     * «New message: текст from: Имя (chatId: 18)». Для шторки разбираем её
     * на имя и текст — внутренние номера человеку показывать незачем.
     */
    private static String senderFrom(String notificationText) {
        if (notificationText == null) return null;
        Matcher matcher = Pattern.compile(" from: (.+?) \\(chatId: \\d+\\)").matcher(notificationText);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String bodyFrom(String notificationText) {
        if (notificationText == null) return "";
        String text = notificationText;
        int from = text.lastIndexOf(" from: ");
        if (from > 0) text = text.substring(0, from);
        if (text.startsWith("New message: ")) text = text.substring("New message: ".length());
        return text.trim();
    }

    private void showNotification(String notificationText, long chatId) {
        // Уведомления о сообщениях можно выключить в настройках (звонки остаются)
        if (!com.example.unlimitedpossibilities12.messenger.AppSettings.messageNotifications(this)) {
            Log.d(TAG, "Уведомления о сообщениях выключены — пропускаем");
            return;
        }
        // То же сообщение может прийти и push-ом — показываем один раз
        if (!markNotified("chat:" + chatId, 6000)) {
            Log.d(TAG, "Уведомление уже показано (push) — пропускаем");
            return;
        }
        createNotificationChannel();

        // По уведомлению из секретного чата открываем секретный экран, а не
        // обычный — иначе переписка E2EE показывалась в PrivateChatActivity
        // с ИИ-функциями и без расшифровки.
        boolean secret = isSecretChatNotification(notificationText);
        Intent intent = new Intent(this, secret ? SecretPrivateChatActivity.class : PrivateChatActivity.class);
        intent.putExtra("chatId", chatId);
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        int notificationId = (int) System.currentTimeMillis();
        PendingIntent pendingIntent = PendingIntent.getActivity(this, notificationId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        // Служебный маркер пользователю не показываем
        String displayText = secret
                ? notificationText.replace(" " + SECRET_MARKER, "").replace(SECRET_MARKER, "")
                : notificationText;

        // В шторке показываем имя отправителя и само сообщение, а не
        // служебную строку сервера: прежде там стояло «New message: привет
        // from: Kenzya (chatId: 18)» — вместе с внутренним номером чата.
        String sender = senderFrom(displayText);
        String body = com.example.unlimitedpossibilities12.messenger.AppSettings.notificationPreview(this)
                ? bodyFrom(displayText)
                : "New message";
        createMessagesChannel();
        Notification notification = new NotificationCompat.Builder(this, MESSAGES_CHANNEL_ID)
                .setContentTitle(sender != null ? sender : (secret ? "New Secret Message" : "New Message"))
                .setContentText(secret ? "New secret message" : body)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build();

        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.notify(notificationId, notification);
        if (com.example.unlimitedpossibilities12.messenger.AppSettings.notificationSound(this)) {
            playNotificationSound();
        }
        Log.d(TAG, "Notification shown for chatId=" + chatId + ": " + notificationText);
    }

    private void playNotificationSound() {
        try {
            if (notificationMediaPlayer == null) {
                notificationMediaPlayer = new MediaPlayer();
                Log.d(TAG, "Created new notification MediaPlayer");
            } else if (notificationMediaPlayer.isPlaying()) {
                notificationMediaPlayer.stop();
                notificationMediaPlayer.reset();
            }
            AssetFileDescriptor afd = getResources().openRawResourceFd(R.raw.zvuk_dlya_soobsen);
            try {
                notificationMediaPlayer.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            } finally {
                afd.close();
            }
            notificationMediaPlayer.setLooping(false);
            notificationMediaPlayer.prepare();
            notificationMediaPlayer.start();
            Log.d(TAG, "Notification sound played");

            notificationMediaPlayer.setOnCompletionListener(mp -> {
                try {
                    mp.reset();
                    mp.release();
                    notificationMediaPlayer = null;
                    Log.d(TAG, "Notification sound completed, MediaPlayer released");
                } catch (IllegalStateException e) {
                    Log.e(TAG, "Error releasing notification MediaPlayer on completion: " + e.getMessage());
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Error playing notification sound: " + e.getMessage());
            releaseNotificationMediaPlayer();
        }
    }

    private void releaseNotificationMediaPlayer() {
        if (notificationMediaPlayer != null) {
            try {
                if (notificationMediaPlayer.isPlaying()) {
                    notificationMediaPlayer.stop();
                }
                notificationMediaPlayer.reset();
                notificationMediaPlayer.release();
                Log.d(TAG, "Notification MediaPlayer released");
            } catch (IllegalStateException e) {
                Log.e(TAG, "Error releasing notification MediaPlayer: " + e.getMessage());
            }
            notificationMediaPlayer = null;
        }
    }

    private void subscribeToChatMessages(long chatId) {
        if (subscribedChatIds.contains(chatId)) {
            Log.d(TAG, "Already subscribed to chatId: " + chatId);
            return;
        }
        // Сервис теперь стартует по требованию, поэтому запрос на подписку может
        // прийти раньше, чем поднимется соединение. Запоминаем и подпишемся,
        // когда оно откроется (иначе обращение к пустому клиенту роняло сервис).
        if (stompClient == null || !(socketOpen || stompClient.isConnected())) {
            pendingChatSubscriptions.add(chatId);
            Log.d(TAG, "Соединение ещё не готово — подписка на чат " + chatId + " отложена");
            return;
        }

        String topic = "/topic/chat/" + chatId + "/messages";
        Log.d(TAG, "Subscribing to chat topic: " + topic);
        Disposable subscription = stompClient.topic(topic)
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            String payload = message.getPayload();
                            Log.d(TAG, "Received message on topic " + topic + ": " + payload);
                            Intent intent = new Intent(ACTION_NEW_MESSAGE);
                            intent.putExtra("messageJson", payload);
                            intent.putExtra("chatId", chatId);
                            LocalBroadcastManager.getInstance(CallService.this).sendBroadcast(intent);
                        },
                        throwable -> {
                            Log.e(TAG, "Chat subscription error for chatId " + chatId + ": " + throwable.getMessage());
                            cleanupAndReconnect();
                        }
                );

        messageSubscriptions.add(subscription);
        subscribedChatIds.add(chatId);
        Log.d(TAG, "Added chat subscription for chatId: " + chatId + ", subscriptions size: " + messageSubscriptions.size());
    }

    private void subscribeToTyping(long chatId) {
        if (typingSubscription != null && !typingSubscription.isDisposed()) {
            Log.d(TAG, "Already subscribed to typing for chatId: " + chatId);
            return;
        }
        if (stompClient == null || !(socketOpen || stompClient.isConnected())) {
            pendingChatSubscriptions.add(chatId);
            Log.d(TAG, "Соединение ещё не готово — подписка на typing " + chatId + " отложена");
            return;
        }

        String typingTopic = "/topic/chat/" + chatId + "/typing";
        Log.d(TAG, "Subscribing to typing topic: " + typingTopic);

        typingSubscription = stompClient.topic(typingTopic)
                .subscribeOn(Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        message -> {
                            String payload = message.getPayload();
                            Log.d(TAG, "Received TYPING event: " + payload);

                            try {
                                JSONObject json = new JSONObject(payload);
                                String type = json.optString("messageType");
                                JSONObject senderJson = json.optJSONObject("sender");
                                String username = senderJson != null ? senderJson.optString("username") : "Кто-то";
                                int senderId = senderJson != null ? senderJson.optInt("id", -1) : -1;

                                // Отправляем локальный broadcast в активность чата
                                Intent intent = new Intent("com.example.unlimitedpossibilities12.TYPING_EVENT");
                                intent.putExtra("chatId", chatId);
                                intent.putExtra("type", type);
                                intent.putExtra("username", username);
                                intent.putExtra("senderId", senderId);

                                LocalBroadcastManager.getInstance(CallService.this).sendBroadcast(intent);
                                Log.d(TAG, "Sent TYPING_EVENT broadcast for chatId=" + chatId + ", type=" + type);

                            } catch (Exception e) {
                                Log.e(TAG, "Error parsing typing payload: " + e.getMessage(), e);
                            }
                        },
                        throwable -> {
                            Log.e(TAG, "Typing subscription error for chatId " + chatId + ": " + throwable.getMessage());
                            // Не переподключаемся здесь — это сделает общий cleanupAndReconnect
                        }
                );

        Log.d(TAG, "Typing subscription added for chatId: " + chatId);
    }

    private void handleIncomingCall(CallRequest callRequest) {
        // Звонок приходит и по сокету, и push-ом — обрабатываем один раз.
        // Окно короткое: номер комнаты у пары собеседников всегда одинаковый
        // (room-1-3), и при длинном окне следующий звонок принимался за повтор.
        // Новый звонок — согласие по нему ещё не отправлялось (см. тот же
        // разбор в handleIncomingGroupCall)
        hasSentAcceptCall = false;
        String roomKey = "call:" + callRequest.getRoomId();
        if (!markNotified(roomKey, 8000)) {
            Log.d(TAG, "Звонок " + callRequest.getRoomId() + " уже обрабатывается — пропускаем");
            return;
        }
        apiService.getUserById(callRequest.getCallerId()).enqueue(new Callback<User>() {
            @Override
            public void onResponse(Call<User> call, Response<User> response) {
                if (response.isSuccessful() && response.body() != null) {
                    callRequest.setCallerName(response.body().getUsername());
                    callRequest.setCallerAvatar(response.body().getAvatar());
                    if (isAppInForeground()) {
                        showIncomingCallDialog(callRequest);
                    } else {
                        showCallNotification(callRequest);
                    }
                }
            }

            @Override
            public void onFailure(Call<User> call, Throwable t) {
                Log.e(TAG, "Failed to fetch caller name: " + t.getMessage());
            }
        });
    }

    private void handleIncomingGroupCall(GroupCallRequest groupCallRequest) {
        /*
         * В эту комнату мы уже перешли — из разговора вдвоём, когда позвали
         * третьего. Приглашение нужно самому разговору, с него начинается
         * знакомство в комнате; а звонить человеку, который и так говорит,
         * незачем.
         */
        String идущая = com.example.unlimitedpossibilities12.messenger.GroupCallActivity.currentRoomId;
        if (идущая != null && идущая.equals(groupCallRequest.getRoomId())) {
            Log.d(TAG, "Приглашение в комнату, где мы уже есть — не звоним");
            return;
        }
        // Новый звонок — значит согласие по нему ещё не отправлялось.
        //
        // Метка «согласие уже отправлено» ставится, чтобы не послать его
        // дважды за один звон, а снималась она только по сигналу о
        // завершении через сеть. Если тот сигнал не дошёл — звонящий закрыл
        // окно, связь мигнула, — метка оставалась, и на следующий звонок
        // телефон показывал кнопку «ответить», но согласия не посылал:
        // человек нажимал, экран звонка открывался, а в разговор он не
        // попадал, и остальные видели его вечно «звонящим».
        hasSentAcceptCall = false;
        // Приходит и по сокету, и push-ом — обрабатываем один раз
        if (!markNotified("call:" + groupCallRequest.getRoomId(), 8000)) {
            Log.d(TAG, "Групповой вызов " + groupCallRequest.getRoomId() + " уже обрабатывается — пропускаем");
            return;
        }
        apiService.getUserById(Integer.parseInt(groupCallRequest.getInitiatorId())).enqueue(new Callback<User>() {
            @Override
            public void onResponse(Call<User> call, Response<User> response) {
                if (response.isSuccessful() && response.body() != null) {
                    groupCallRequest.setInitiatorName(response.body().getUsername());
                    if (isAppInForeground()) {
                        showIncomingCallDialog(groupCallRequest);
                    } else {
                        showCallNotification(groupCallRequest);
                    }
                }
            }

            @Override
            public void onFailure(Call<User> call, Throwable t) {
                Log.e(TAG, "Failed to fetch initiator name: " + t.getMessage());
            }
        });
    }

    private boolean isAppInForeground() {
        boolean isForeground = ((App) getApplication()).isAppInForeground();
        Log.d(TAG, "Checked isAppInForeground: " + isForeground);
        return isForeground;
    }

    private void showIncomingCallDialog(Object callRequest) {
        Activity currentActivity = ((App) getApplication()).getCurrentActivity();
        Intent intent;

        if (callRequest instanceof CallRequest) {
            intent = new Intent(ACTION_SHOW_CALL_DIALOG);
            intent.putExtra("callRequest", (CallRequest) callRequest);
        } else if (callRequest instanceof GroupCallRequest) {
            GroupCallRequest groupCallRequest = (GroupCallRequest) callRequest;
            intent = new Intent(ACTION_SHOW_CALL_DIALOG);
            intent.putExtra("groupCallRequest", groupCallRequest);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        } else {
            Log.e(TAG, "Unknown call request type");
            return;
        }

        if (currentActivity != null && !currentActivity.isFinishing() && !currentActivity.isDestroyed()) {
            if (currentActivity instanceof MessengerMainActivity ||
                    currentActivity instanceof UserProfileActivity) {
                LocalBroadcastManager.getInstance(currentActivity).sendBroadcast(intent);
                Log.d(TAG, "Sent local broadcast to show call dialog in " + currentActivity.getClass().getSimpleName());
            } else {
                Log.w(TAG, "Current activity is not supported for call dialog: " + currentActivity.getClass().getSimpleName());
                if (callRequest instanceof CallRequest) {
                    intent = new Intent(this, MessengerMainActivity.class);
                    intent.putExtra("showCallDialog", true);
                    intent.putExtra("callRequest", (CallRequest) callRequest);
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(intent);
                    Log.d(TAG, "Started MessengerMainActivity for call dialog from unsupported activity");
                } else {
                    intent = new Intent(this, MessengerMainActivity.class);
                    intent.putExtra("showGroupCallDialog", true);
                    intent.putExtra("groupCallRequest", (GroupCallRequest) callRequest);
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(intent);
                    Log.d(TAG, "Started MessengerMainActivity for group call dialog from unsupported activity");
                }
            }
        } else {
            if (callRequest instanceof CallRequest) {
                intent = new Intent(this, MessengerMainActivity.class);
                intent.putExtra("showCallDialog", true);
                intent.putExtra("callRequest", (CallRequest) callRequest);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            } else {
                intent = new Intent(this, MessengerMainActivity.class);
                intent.putExtra("showGroupCallDialog", true);
                intent.putExtra("groupCallRequest", (GroupCallRequest) callRequest);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            }
            startActivity(intent);
            Log.d(TAG, "No current activity, started MessengerMainActivity for call dialog: " + intent.getComponent().getClassName());
        }
        playCallSound();
    }

    private void showCallNotification(Object callRequest) {
        Intent acceptIntent = new Intent(this, CallActionReceiver.class);
        acceptIntent.setAction("ACCEPT_CALL");
        int notificationId = (int) System.currentTimeMillis();
        acceptIntent.putExtra("notificationId", notificationId);
        String title;
        int icon;
        String roomId;
        String callerName;

        if (callRequest instanceof CallRequest) {
            CallRequest request = (CallRequest) callRequest;
            acceptIntent.putExtra("callRequest", request);
            roomId = request.getRoomId();
            callerName = request.getCallerName();
            switch (request.getType()) {
                case "video":
                    title = "Incoming Video Call";
                    icon = R.drawable.ic_video_call;
                    break;
                case "translate":
                    title = "Incoming Voice Call Translation";
                    icon = R.drawable.ic_translate_call;
                    break;
                case "voice_secure":
                    title = "Incoming Secure Call (E2EE)";
                    icon = R.drawable.ic_lock;  // ← твоя иконка замка
                    break;
                case "voice":
                default:
                    title = "Incoming Voice Call";
                    icon = android.R.drawable.ic_menu_call;
                    break;
            }
        } else if (callRequest instanceof GroupCallRequest) {
            GroupCallRequest request = (GroupCallRequest) callRequest;
            acceptIntent.putExtra("groupCallRequest", request);
            roomId = request.getRoomId();
            callerName = request.getInitiatorName();
            title = "Incoming Group Call";
            icon = R.drawable.ic_group_call;
        } else {
            Log.e(TAG, "Unknown call request type");
            return;
        }

        Intent rejectIntent = new Intent(this, CallActionReceiver.class);
        rejectIntent.setAction("REJECT_CALL");
        rejectIntent.putExtra("notificationId", notificationId);
        if (callRequest instanceof CallRequest) {
            rejectIntent.putExtra("callRequest", (CallRequest) callRequest);
        } else {
            rejectIntent.putExtra("groupCallRequest", (GroupCallRequest) callRequest);
        }

        PendingIntent acceptPendingIntent = PendingIntent.getBroadcast(this, 0, acceptIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent rejectPendingIntent = PendingIntent.getBroadcast(this, 1, rejectIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        // Звонок сам выходит на экран: иначе телефон звонил, но ответить можно
        // было, только раскрыв шторку и найдя уведомление
        Intent screenIntent = new Intent(this, com.example.unlimitedpossibilities12.messenger.IncomingCallActivity.class);
        screenIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        screenIntent.putExtra("notificationId", notificationId);
        if (callRequest instanceof CallRequest) {
            screenIntent.putExtra("callRequest", (CallRequest) callRequest);
        } else if (callRequest instanceof GroupCallRequest) {
            screenIntent.putExtra("groupCallRequest", (GroupCallRequest) callRequest);
        }
        PendingIntent screenPendingIntent = PendingIntent.getActivity(this, 2, screenIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        createIncomingCallChannel();

        androidx.core.app.Person caller = new androidx.core.app.Person.Builder()
                .setName(callerName)
                .setImportant(true)
                .build();

        Notification notification = new NotificationCompat.Builder(this, INCOMING_CHANNEL_ID)
                // Системный стиль звонка подставляет свой текст вместо нашего,
                // и в шторке пропадал вид звонка: видео и перевод выглядели как
                // обычный. Подпись кладём туда, где стиль её показывает.
                .setStyle(NotificationCompat.CallStyle.forIncomingCall(
                                caller, rejectPendingIntent, acceptPendingIntent)
                        .setVerificationText(title))
                .setContentTitle(callerName)
                .setContentText(title)
                .setSmallIcon(icon)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setFullScreenIntent(screenPendingIntent, true)
                .setContentIntent(screenPendingIntent)
                .setAutoCancel(true)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build();

        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);

        Vibrator vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(500);
            }
        }

        manager.notify(notificationId, notification);

        // Снимок звонящего подгружаем следом: уведомление должно появиться сразу,
        // а картинка приедет через мгновение и заменит букву имени
        String avatarPath = callRequest instanceof CallRequest
                ? ((CallRequest) callRequest).getCallerAvatar() : null;
        if (avatarPath != null && !avatarPath.isEmpty()) {
            final String avatarUrl = "https://unlimitedpossibilities12.org" + avatarPath;
            final String name = callerName;
            final int shownId = notificationId;
            final int smallIcon = icon;
            final String text = title;
            new Thread(() -> {
                try {
                    android.graphics.Bitmap photo = com.bumptech.glide.Glide.with(getApplicationContext())
                            .asBitmap()
                            .load(avatarUrl)
                            .circleCrop()
                            .submit(256, 256)
                            .get();

                    androidx.core.app.Person withPhoto = new androidx.core.app.Person.Builder()
                            .setName(name)
                            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(photo))
                            .setImportant(true)
                            .build();

                    Notification withAvatar = new NotificationCompat.Builder(this, INCOMING_CHANNEL_ID)
                            .setStyle(NotificationCompat.CallStyle.forIncomingCall(
                                            withPhoto, rejectPendingIntent, acceptPendingIntent)
                                    .setVerificationText(text))
                            .setContentTitle(name)
                            .setContentText(text)
                            .setSmallIcon(smallIcon)
                            .setLargeIcon(photo)
                            .setCategory(NotificationCompat.CATEGORY_CALL)
                            .setFullScreenIntent(screenPendingIntent, true)
                            .setContentIntent(screenPendingIntent)
                            .setAutoCancel(true)
                            .setOngoing(true)
                            .setPriority(NotificationCompat.PRIORITY_HIGH)
                            .build();
                    manager.notify(shownId, withAvatar);
                } catch (Exception e) {
                    Log.w(TAG, "Снимок звонящего не загрузился: " + e.getMessage());
                }
            }).start();
        }

        playCallSound();
        Log.d(TAG, "Call notification shown for roomId: " + roomId + ", type: " + (callRequest instanceof CallRequest ? ((CallRequest) callRequest).getType() : "group") + ", icon: " + icon);
    }

    /** Приглушить звонок, не отвечая и не отклоняя: кнопка в окне входящего. */
    public static void silenceRinging() {
        CallService service = activeInstance;
        if (service != null) service.stopCallSound();
    }

    public void playCallSound() {
        if (isCallSoundPlaying) {
            Log.d(TAG, "Call sound already playing, skipping");
            return;
        }
        try {
            if (callMediaPlayer == null) {
                callMediaPlayer = new MediaPlayer();
                Log.d(TAG, "Created new call MediaPlayer");
            } else if (callMediaPlayer.isPlaying()) {
                callMediaPlayer.stop();
                callMediaPlayer.reset();
            }
            AssetFileDescriptor afd = getResources().openRawResourceFd(R.raw.melodiya_kovboy);
            try {
                callMediaPlayer.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            } finally {
                afd.close();
            }
            callMediaPlayer.setLooping(true);
            callMediaPlayer.prepare();
            callMediaPlayer.start();
            isCallSoundPlaying = true;
            Log.d(TAG, "Call sound started");
        } catch (Exception e) {
            Log.e(TAG, "Error playing call sound: " + e.getMessage());
            releaseCallMediaPlayer();
        }
    }

    public void stopCallSound() {
        releaseCallMediaPlayer();
    }

    private void releaseCallMediaPlayer() {
        if (callMediaPlayer != null) {
            try {
                if (callMediaPlayer.isPlaying()) {
                    callMediaPlayer.stop();
                    Log.d(TAG, "Call sound stopped");
                }
                callMediaPlayer.reset();
                callMediaPlayer.release();
                Log.d(TAG, "Call MediaPlayer released");
            } catch (IllegalStateException e) {
                Log.e(TAG, "Error releasing call MediaPlayer: " + e.getMessage());
            }
            callMediaPlayer = null;
            isCallSoundPlaying = false;
        }
    }

    public void sendSignal(String type, String roomId) {
        if ("acceptCall".equals(type) && hasSentAcceptCall) {
            Log.d(TAG, "acceptCall signal already sent for roomId: " + roomId);
            return;
        }
        if (stompClient != null && stompClient.isConnected()) {
            try {
                JSONObject signal = new JSONObject();
                signal.put("from", currentUserId);
                JSONObject signalData = new JSONObject();
                signalData.put("type", type);
                signal.put("signal", signalData);
                String jsonBody = signal.toString();
                Log.d(TAG, "Sending signal: " + jsonBody + " to /app/signal/" + roomId);
                stompClient.send("/app/signal/" + roomId, jsonBody)
                        .subscribeOn(Schedulers.io())
                        .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                        .subscribe(
                                () -> {
                                    Log.d(TAG, "Signal sent successfully: " + jsonBody);
                                    if ("acceptCall".equals(type)) {
                                        hasSentAcceptCall = true;
                                    }
                                },
                                throwable -> {
                                    Log.e(TAG, "Error sending signal: " + throwable.getMessage());
                                    cleanupAndReconnect();
                                }
                        );
            } catch (Exception e) {
                Log.e(TAG, "Error creating signal JSON: " + e.getMessage());
                cleanupAndReconnect();
            }
        } else {
            Log.e(TAG, "STOMP client not connected, cannot send signal for type: " + type);
            cleanupAndReconnect();
        }
    }

    public void requestUserStatus(long userId) {
        if (stompClient != null && stompClient.isConnected()) {
            try {
                JSONObject payload = new JSONObject();
                payload.put("userId", userId);
                stompClient.send("/app/requestUserStatus", payload.toString())
                        .subscribeOn(Schedulers.io())
                        .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                        .subscribe(
                                () -> Log.d(TAG, "Requested status for userId: " + userId),
                                throwable -> {
                                    Log.e(TAG, "Error requesting user status: " + throwable.getMessage());
                                    cleanupAndReconnect();
                                }
                        );
            } catch (Exception e) {
                Log.e(TAG, "Error creating requestUserStatus JSON: " + e.getMessage());
                cleanupAndReconnect();
            }
        } else {
            Log.w(TAG, "STOMP client not connected, cannot request status for userId: " + userId);
            cleanupAndReconnect();
        }
    }

    public StompClient getStompClient() {
        return stompClient;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    private void saveRejectedCall(CallRequest callRequest, GroupCallRequest groupCallRequest) {
        OkHttpClient client = com.example.unlimitedpossibilities12.api.AuthToken.httpClient();
        MediaType JSON = MediaType.parse("application/json; charset=utf-8");
        JSONObject callData = new JSONObject();
        try {
            Log.d(TAG, "saveRejectedCall called with callRequest: " + (callRequest != null ? callRequest.toString() : "null") + ", groupCallRequest: " + (groupCallRequest != null ? groupCallRequest.toString() : "null"));
            if (groupCallRequest != null) {
                // Групповой звонок (оставляем как есть, чтобы поддерживать текущую функциональность)
                callData.put("initiatorId", groupCallRequest.getInitiatorId());
                JSONArray participantIds = new JSONArray();
                participantIds.put(groupCallRequest.getInitiatorId());
                for (String recipientId : groupCallRequest.getRecipientIds()) {
                    participantIds.put(recipientId);
                }
                callData.put("participants", participantIds);
                callData.put("direction", "incoming");
                callData.put("status", "rejected");
                callData.put("callType", "group");
                callData.put("timestamp", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date()));
                callData.put("roomId", groupCallRequest.getRoomId());
            } else if (callRequest != null) {
                // Индивидуальный звонок (идентично VoiceCallActivity.saveCall)
                Log.d(TAG, "CallerId value: " + callRequest.getCallerId()); // Убрано getClass()
                Log.d(TAG, "CurrentUserId value: " + currentUserId); // Убрано getClass()
                Log.d(TAG, "Call type: " + callRequest.getType()); // Логируем тип звонка
                callData.put("caller", callRequest.getCallerId());
                callData.put("receiver", currentUserId);
                callData.put("direction", "incoming");
                callData.put("status", "rejected");
                callData.put("callType", callRequest.getType()); // Используем callRequest.getType()
                callData.put("timestamp", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date()));
                callData.put("roomId", callRequest.getRoomId());
            } else {
                Log.e(TAG, "No valid call request provided for saving rejected call");
                return;
            }

            RequestBody body = RequestBody.create(callData.toString(), JSON);
            Request request = new Request.Builder()
                    .url("https://unlimitedpossibilities12.org/api/calls?userId=" + currentUserId)
                    .post(body)
                    .build();

            new Thread(() -> {
                try (okhttp3.Response response = client.newCall(request).execute()) {
                    if (response.isSuccessful()) {
                        Log.d(TAG, "Rejected call saved to server with callType: " + callData.getString("callType") + ", JSON: " + callData.toString());
                    } else {
                        Log.e(TAG, "Failed to save rejected call, response code: " + response.code() + ", response body: " + (response.body() != null ? response.body().string() : "null"));
                    }
                } catch (IOException | JSONException e) {
                    Log.e(TAG, "Error saving rejected call: " + e.getMessage());
                }
            }).start();
        } catch (JSONException e) {
            Log.e(TAG, "Error creating rejected call JSON: " + e.getMessage());
        }
    }

    @Override
    public void onDestroy() {
        serviceDestroyed = true;
        activeInstance = null;
        super.onDestroy();
        stopHeartbeat();
        try {
            if (stompClient != null) {
                for (Disposable subscription : messageSubscriptions) {
                    subscription.dispose();
                }
                messageSubscriptions.clear();
                subscribedChatIds.clear();

                // ← НОВОЕ: отписка от typing-подписки (чтобы не было утечек памяти)
                if (typingSubscription != null && !typingSubscription.isDisposed()) {
                    typingSubscription.dispose();
                    typingSubscription = null;
                    Log.d(TAG, "Typing subscription disposed in onDestroy");
                }

                stompClient.disconnect();
                stompClient = null;
                Log.d(TAG, "Disconnected WebSocket for STOP_SERVICE");
            }
            releaseCallMediaPlayer();
            releaseNotificationMediaPlayer();
            Log.d(TAG, "CallService destroyed");
        } catch (Exception e) {
            Log.e(TAG, "Error during cleanup and stop: " + e.getMessage());
        }
        stopSelf();
    }
}