package com.example.unlimitedpossibilities12.messenger;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.unlimitedpossibilities12.R;
import com.example.unlimitedpossibilities12.api.User;

import org.webrtc.EglBase;
import org.webrtc.EglRenderer;
import org.webrtc.RendererCommon;
import org.webrtc.SurfaceViewRenderer;
import org.webrtc.VideoFrame;
import org.webrtc.VideoSink;
import org.webrtc.VideoTrack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class VideoParticipantsAdapter extends RecyclerView.Adapter<VideoParticipantsAdapter.VideoViewHolder> {
    private static final String TAG = "VideoParticipantsAdapter";
    private List<User> participants;
    private String currentUserId;
    private EglBase eglBase;
    private OnCameraToggleListener cameraToggleListener;
    private Map<String, Boolean> cameraStates;
    private Map<String, SurfaceViewRenderer> videoViews;
    private Map<String, Boolean> videoViewInitialized;
    private Map<String, Boolean> videoTracksBound;
    private Map<String, VideoTrack> boundVideoTracks;

    /** Форма плиток: по потоку каждого участника. */
    public static final String MODE_AUTO = "auto";
    /** Форма плиток: у всех принудительно горизонтальная. */
    public static final String MODE_LANDSCAPE = "landscape";
    /** Форма плиток: у всех принудительно вертикальная. */
    public static final String MODE_PORTRAIT = "portrait";

    private static final float ASPECT_LANDSCAPE = 16f / 9f;
    private static final float ASPECT_PORTRAIT = 9f / 16f;

    private String tileMode = MODE_AUTO;

    /* Развёрнутая плитка: чей-то экран или лицо во всю сетку.
       Плитки мелкие, показанную страницу на них не прочесть. */
    private String развёрнутый = null;
    /** Кого извещать, когда плитку развернули или свернули. */
    public interface НаРазворот { void случилось(String userId); }
    private НаРазворот слушательРазворота;

    public void слушатьРазворот(НаРазворот слушатель) { слушательРазворота = слушатель; }

    public String кторазвёрнут() { return развёрнутый; }

    /** Развернуть плитку участника во всю сетку; повторно — свернуть. */
    public void переключитьРазворот(String userId) {
        развёрнутый = userId != null && userId.equals(развёрнутый) ? null : userId;
        if (слушательРазворота != null) слушательРазворота.случилось(развёрнутый);
        notifyDataSetChanged();
    }

    /** Свернуть, если развёрнутого участника больше нет в разговоре. */
    public void свернутьЕслиУшёл() {
        if (развёрнутый == null) return;
        for (User человек : participants) {
            if (String.valueOf(человек.getId()).equals(развёрнутый)) return;
        }
        переключитьРазворот(развёрнутый);
    }
    /** userId -> соотношение сторон входящего видео (ширина / высота). */
    private final Map<String, Float> videoAspects = new HashMap<>();

    public interface OnCameraToggleListener {
        void onCameraToggle(boolean enable);
    }

    public VideoParticipantsAdapter(List<User> participants, String currentUserId, EglBase remoteEglBase, OnCameraToggleListener cameraToggleListener) {
        this.participants = participants;
        this.currentUserId = currentUserId;
        this.eglBase = remoteEglBase;
        this.cameraToggleListener = cameraToggleListener;
        this.cameraStates = new HashMap<>();
        this.videoViews = new HashMap<>();
        this.videoViewInitialized = new HashMap<>();
        this.videoTracksBound = new HashMap<>();
        this.boundVideoTracks = new HashMap<>();
        for (User user : participants) {
            String userId = String.valueOf(user.getId());
            cameraStates.put(userId, false);
            videoViewInitialized.put(userId, false);
            videoTracksBound.put(userId, false);
        }
        setHasStableIds(true);
        Log.d(TAG, "Adapter initialized with currentUserId=" + currentUserId + ", participants size=" + participants.size());

        for (User user : participants) {
            String userId = String.valueOf(user.getId());
            cameraStates.put(userId, false);
            videoViewInitialized.put(userId, false);
            videoTracksBound.put(userId, false);
            boundVideoTracks.put(userId, null); // Явно очищаем трек
        }
        Log.d(TAG, "Adapter initialized with ...");
    }

    @Override
    public long getItemId(int position) {
        return participants.get(position).getId();
    }

    public boolean isVideoViewInitialized(String userId) {
        return videoViewInitialized.getOrDefault(userId, false);
    }

    public void setVideoViewInitialized(String userId, boolean initialized) {
        videoViewInitialized.put(userId, initialized);
        Log.d(TAG, "setVideoViewInitialized: userId=" + userId + ", initialized=" + initialized);
    }

    public boolean isVideoTrackBound(String userId) {
        return videoTracksBound.getOrDefault(userId, false);
    }

    public void setVideoTrackBound(String userId, boolean bound) {
        videoTracksBound.put(userId, bound);
        Log.d(TAG, "setVideoTrackBound: userId=" + userId + ", bound=" + bound);
    }

    public SurfaceViewRenderer getVideoView(String userId) {
        SurfaceViewRenderer videoView = videoViews.get(userId);
        Log.d(TAG, "getVideoView: userId=" + userId + ", videoView=" + (videoView != null ? videoView.toString() : "null"));
        return videoView;
    }

    public void setVideoTrack(String userId, VideoTrack videoTrack) {
        // [ДОБАВЛЕНО]: Игнорируем локального пользователя

        Log.d(TAG, "setVideoTrack: userId=" + userId + ", videoTrack=" + (videoTrack != null ? "not null" : "null"));

        // [КРИТИЧЕСКОЕ ИСПРАВЛЕНИЕ]: Сохраняем трек и сбрасываем флаг привязки
        // Пояснение: активность уже могла привязать sink вручную — мы перезапишем и привяжем правильно
        boundVideoTracks.put(userId, videoTrack);
        setVideoTrackBound(userId, false);  // Принудительно сбрасываем — будем привязывать заново
        setCameraState(userId, videoTrack != null);

        SurfaceViewRenderer videoView = videoViews.get(userId);
        if (videoView == null) {
            Log.w(TAG, "VideoView is null for userId: " + userId + " — track saved, will bind in onBindViewHolder");
            int position = getParticipantPosition(userId);
            if (position != -1) {
                notifyItemChanged(position);
            }
            return;
        }

        runOnUiThread(() -> {
            videoView.setVisibility(View.VISIBLE);
            videoView.clearImage();  // [НОВОЕ]: очищаем старое изображение на всякий случай
            videoView.requestLayout();

            Log.d(TAG, "setVideoTrack: forcing re-attachment for userId=" + userId + ", width=" + videoView.getWidth() + ", height=" + videoView.getHeight());

            // Принудительно привязываем с увеличенным числом попыток
            attachSinkWithRetry(videoView, userId, videoTrack, 0, 6);  // Увеличили до 6 попыток

            int position = getParticipantPosition(userId);
            if (position != -1) {
                notifyItemChanged(position);
            }
        });
    }

    public void setCameraState(String userId, boolean isCameraOn) {
        // [ДОБАВЛЕНО]: Игнорируем локального пользователя

        Log.d(TAG, "setCameraState: userId=" + userId + ", isCameraOn=" + isCameraOn);
        cameraStates.put(userId, isCameraOn);
        runOnUiThread(() -> {
            int position = getParticipantPosition(userId);
            if (position != -1) {
                notifyItemChanged(position);
            }
        });
    }

    private int getParticipantPosition(String userId) {
        /* Себя в сетке тоже показываем, поэтому места считаем подряд.
           Пока себя пропускали, своя плитка не обновлялась вовсе: место
           для неё не находилось, и на ней оставался последний кадр. */
        int position = 0;
        for (User user : participants) {
            {
                if (String.valueOf(user.getId()).equals(userId)) {
                    return position;
                }
                position++;
            }
        }
        Log.w(TAG, "getParticipantPosition: userId=" + userId + " not found in filtered participants");
        return -1;
    }

    private void runOnUiThread(Runnable runnable) {
        new Handler(Looper.getMainLooper()).post(runnable);
    }

    public void updateParticipants(List<User> newParticipants) {
        Log.d(TAG, "updateParticipants: old size=" + participants.size() + ", new size=" + newParticipants.size());
        Map<String, Boolean> newCameraStates = new HashMap<>();
        Map<String, Boolean> newVideoViewInitialized = new HashMap<>();
        Map<String, Boolean> newVideoTracksBound = new HashMap<>();
        Map<String, VideoTrack> newBoundVideoTracks = new HashMap<>();
        for (User user : newParticipants) {
            String userId = String.valueOf(user.getId());
            // [ДОБАВЛЕНО]: Пропускаем локального пользователя
            if (!userId.equals(currentUserId)) {
                newCameraStates.put(userId, cameraStates.getOrDefault(userId, false));
                newVideoViewInitialized.put(userId, videoViewInitialized.getOrDefault(userId, false));
                newVideoTracksBound.put(userId, videoTracksBound.getOrDefault(userId, false));
                newBoundVideoTracks.put(userId, boundVideoTracks.getOrDefault(userId, null));
            }
        }
        cameraStates = newCameraStates;
        videoViewInitialized = newVideoViewInitialized;
        videoTracksBound = newVideoTracksBound;
        boundVideoTracks = newBoundVideoTracks;
        this.participants = newParticipants;
        notifyDataSetChanged();
    }

    @Override
    public VideoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_video_participant, parent, false);
        VideoViewHolder holder = new VideoViewHolder(view);
        try {
            holder.videoView.init(eglBase.getEglBaseContext(), new RendererCommon.RendererEvents() {
                @Override
                public void onFirstFrameRendered() {
                    Log.d(TAG, "First frame rendered for holder position: " + holder.getAdapterPosition());
                    // Чей это кадр, спрашиваем у самой карточки, а не у её места
                    // в сетке: при развороте список свёрнут до одного, и по месту
                    // кадр записывался не тому участнику.
                    String userId = holder.чья;
                    if (userId != null && isVideoTrackBound(userId)) {
                        holder.videoView.invalidate();
                    }
                }
                @Override
                public void onFrameResolutionChanged(int videoWidth, int videoHeight, int rotation) {
                    Log.d(TAG, "Frame resolution changed: " + videoWidth + "x" + videoHeight
                            + ", rotation " + rotation + " for position: " + holder.getAdapterPosition()
                            + ", чья=" + holder.чья);

                    // Запоминаем реальные пропорции отправителя — по ним режим
                    // auto подбирает форму плитки. При повороте на 90/270
                    // ширина и высота меняются местами.
                    int width = videoWidth;
                    int height = videoHeight;
                    if (rotation == 90 || rotation == 270) {
                        int tmp = width;
                        width = height;
                        height = tmp;
                    }
                    final String userId = holder.чья;
                    if (userId != null && width > 0 && height > 0) {
                        videoAspects.put(userId, (float) width / (float) height);
                    }

                    // Переносим requestLayout в UI-поток
                    holder.videoView.post(() -> {
                        if (userId != null) applyTileShape(holder, userId);
                        holder.videoView.requestLayout();
                        holder.videoView.invalidate();
                        Log.d(TAG, "Frame resolution changed: triggered layout in UI thread for position: " + holder.getAdapterPosition());
                    });
                }
            });
            holder.videoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
            // setEnableHardwareScaler(true) намеренно НЕ включаем: он ужимает буфер
            // поверхности до размера кадра и растягивает его компоновщиком, из-за
            // чего вписывание в плитку получается неточным. У локального вида он
            // выключен по той же причине.
            holder.videoView.setZOrderMediaOverlay(true);
            holder.isInitialized = true;
            Log.d(TAG, "Initialized SurfaceViewRenderer in onCreateViewHolder");
        } catch (Exception e) {
            Log.e(TAG, "Error initializing SurfaceViewRenderer: " + e.getMessage(), e);
        }
        return holder;
    }

    /** Текущий режим формы плиток. */
    public String getTileMode() {
        return tileMode;
    }

    /**
     * Переключает форму плиток участников.
     * MODE_AUTO подбирает форму по реальному разрешению потока каждого,
     * MODE_LANDSCAPE и MODE_PORTRAIT делают все плитки одинаковыми.
     */
    /**
     * Запомнить форму кадра собеседника и подогнать его плитку.
     *
     * Свой обработчик рисователя у плитки есть, но экран звонка, получив
     * дорожку, пересоздаёт рисователь и вешает собственный — и о форме
     * кадра плитка больше не узнаёт. Тогда она остаётся при запасной 16:9,
     * хотя пришёл, скажем, экран 5:4: коробка выходит ниже кадра, и
     * картинка лезет за её края. Поэтому экран звонка сообщает форму сюда.
     */
    public void запомнитьФормуКадра(String userId, int ширина, int высота, int поворот) {
        if (userId == null || ширина <= 0 || высота <= 0) return;
        int ш = ширина, в = высота;
        if (поворот == 90 || поворот == 270) { int т = ш; ш = в; в = т; }
        float форма = (float) ш / (float) в;
        /* Порог пошире: связь то и дело подтягивает разрешение (640x352,
           960x528, 1280x720 — форма та же), и на каждое такое колебание
           плитка перекладывалась бы заново. */
        Float прежняя = videoAspects.get(userId);
        if (прежняя != null && Math.abs(прежняя - форма) < 0.03f) return;
        videoAspects.put(userId, форма);
        runOnUiThread(() -> {
            if (userId.equals(развёрнутый)) { notifyItemChanged(0); return; }
            for (int i = 0; i < participants.size(); i++) {
                if (String.valueOf(participants.get(i).getId()).equals(userId)) { notifyItemChanged(i); return; }
            }
        });
    }

    public void setTileMode(String mode) {
        if (mode == null) mode = MODE_AUTO;
        if (mode.equals(tileMode)) return;
        tileMode = mode;
        Log.d(TAG, "Режим формы плиток: " + tileMode);
        notifyDataSetChanged();
    }

    /** Пропорции плитки участника (ширина / высота) с учётом выбранного режима. */
    private float getTileAspect(String userId) {
        if (MODE_LANDSCAPE.equals(tileMode)) return ASPECT_LANDSCAPE;
        if (MODE_PORTRAIT.equals(tileMode)) return ASPECT_PORTRAIT;
        Float aspect = videoAspects.get(userId);
        // Пока разрешение потока неизвестно, показываем привычную горизонтальную плитку.
        if (aspect == null || aspect <= 0f) return ASPECT_LANDSCAPE;
        /*
         * Форму берём от кадра, но в пределах.
         *
         * Вертикальная картинка с телефона иначе растягивала свою плитку
         * на пол-экрана: ряды выходили разной высоты, а подпись уезжала за
         * нижний край. А если всех ровнять по горизонтали, вертикальная
         * картинка ложится боком — так у меня и вышло. Предел 3:4 вниз
         * и 16:9 вверх: плитка остаётся вертикальной, но соразмерной.
         */
        if (participants.size() > 2) return Math.max(0.75f, Math.min(aspect, ASPECT_LANDSCAPE));
        return aspect;
    }

    /**
     * Подгоняет высоту контейнера видео под нужные пропорции.
     * В разметке высота задана лишь как значение по умолчанию — реальную
     * ставим здесь, когда известна ширина ячейки.
     */
    private void applyTileShape(VideoViewHolder holder, String userId) {
        final View container = holder.videoContainer;
        if (container == null) return;

        final Runnable apply = () -> {
            int width = container.getWidth();
            if (width <= 0) return;

            if (развёрнутый != null) {
                // Развёрнутая плитка занимает всю сетку
                View сетка = (View) holder.itemView.getParent();
                int высотаСетки = сетка != null ? сетка.getHeight() : 0;
                if (высотаСетки <= 0) {
                    высотаСетки = Math.round(
                            container.getResources().getDisplayMetrics().heightPixels * 0.6f);
                }
                int своё = Math.max(1, высотаСетки - holder.usernameTextView.getHeight() - 16);
                /* Высоту держим по форме самого кадра: иначе у широкого экрана
                   с компьютера сверху и снизу зияют чёрные поля во всю плитку. */
                Float форма = videoAspects.get(userId);
                if (форма != null && форма > 0f) {
                    своё = Math.max(1, Math.min(своё, Math.round(width / форма)));
                }
                ViewGroup.LayoutParams пар = container.getLayoutParams();
                if (пар != null && пар.height != своё) {
                    пар.height = своё;
                    container.setLayoutParams(пар);
                }
                return;
            }

            int height = Math.round(width / getTileAspect(userId));
            // Вертикальная плитка на всю ширину экрана вышла бы выше экрана —
            // ограничиваем половиной высоты дисплея.
            int maxHeight = Math.round(container.getResources().getDisplayMetrics().heightPixels * 0.5f);
            height = Math.max(1, Math.min(height, maxHeight));

            ViewGroup.LayoutParams params = container.getLayoutParams();
            if (params != null && params.height != height) {
                params.height = height;
                container.setLayoutParams(params);
            }
        };

        if (container.getWidth() > 0) {
            apply.run();
        } else {
            container.post(apply); // ширина ячейки ещё не измерена
        }
    }

    /**
     * Прячет надпись «No Video» в ЭТОЙ карточке участника.
     * Раньше здесь было videoView.getRootView().findViewById(...), а getRootView()
     * возвращает корень всей иерархии активности, поэтому findViewById находил
     * первый попавшийся no_video_text в списке — то есть надпись чужого участника.
     */
    private void hideNoVideoLabelFor(SurfaceViewRenderer videoView) {
        View itemRoot = (View) videoView.getParent();
        if (itemRoot == null) return;
        View noVideoText = itemRoot.findViewById(R.id.no_video_text);
        if (noVideoText != null) noVideoText.setVisibility(View.GONE);
    }

    private void attachSinkWithRetry(SurfaceViewRenderer videoView, String userId, VideoTrack videoTrack, int attempt, int maxAttempts) {
        videoView.post(() -> {
            int width = videoView.getWidth();
            int height = videoView.getHeight();
            Log.d(TAG, "attachSinkWithRetry attempt=" + attempt + ", width=" + width + ", height=" + height + " for userId=" + userId);
            if (width > 0 && height > 0) {
                if (videoTrack != null && !isVideoTrackBound(userId)) {
                    VideoTrack oldTrack = boundVideoTracks.get(userId);
                    if (oldTrack != null) {
                        oldTrack.removeSink(videoView);
                    }
                    videoTrack.addSink(videoView);
                    boundVideoTracks.put(userId, videoTrack);
                    setVideoTrackBound(userId, true);
                    Log.d(TAG, "Attached video track after layout ready for userId: " + userId);
                    videoView.invalidate();
                    hideNoVideoLabelFor(videoView);
                    /* Перекладывать плитку заново здесь не нужно: картинка уже
                       пошла в этот рисователь. А если просить перекладку, выходит
                       круг — перекладка заново привязывает дорожку, та снова
                       просит перекладку, и так без конца: плитка не успевала
                       отозваться на касание, и развернуть её не получалось. */
                } else if (videoTrack != null) {
                    Log.d(TAG, "Video track already bound or null for userId: " + userId);
                }
            } else if (attempt < maxAttempts) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> attachSinkWithRetry(videoView, userId, videoTrack, attempt + 1, maxAttempts), 100);
            } else {
                Log.e(TAG, "Failed to attach sink after " + maxAttempts + " attempts — sizes still 0 for userId: " + userId);
                // Fallback: attach anyway
                if (videoTrack != null && !isVideoTrackBound(userId)) {
                    videoTrack.addSink(videoView);
                    boundVideoTracks.put(userId, videoTrack);
                    setVideoTrackBound(userId, true);
                    Log.d(TAG, "Fallback: Attached video track despite zero sizes for userId: " + userId);
                    videoView.invalidate();
                    hideNoVideoLabelFor(videoView);
                    /* Перекладывать плитку заново здесь не нужно: картинка уже
                       пошла в этот рисователь. А если просить перекладку, выходит
                       круг — перекладка заново привязывает дорожку, та снова
                       просит перекладку, и так без конца: плитка не успевала
                       отозваться на касание, и развернуть её не получалось. */
                }
            }
        });
    }

    // [ИЗМЕНЕНО]: Учитываем исключение локального участника
    private String getUserIdFromPosition(int position) {
        User user = getFilteredParticipant(position);
        if (user != null) {
            return String.valueOf(user.getId());
        }
        Log.w(TAG, "getUserIdFromPosition: No user found for position=" + position);
        return null;
    }

    @Override
    public void onBindViewHolder(@NonNull VideoViewHolder holder, int position) {
        // [ДОБАВЛЕНО]: Получаем отфильтрованный список участников, исключая текущего пользователя
        User user = getFilteredParticipant(position);
        String userId = String.valueOf(user.getId());
        Log.d(TAG, "onBindViewHolder: position=" + position + ", userId=" + userId + ", width=" + holder.videoView.getWidth() + ", height=" + holder.videoView.getHeight());

        // Себя помечаем и на плитке — как в списке участников и как в вебе
        holder.usernameTextView.setText(userId.equals(currentUserId)
                ? user.getUsername() + " (you)"
                : user.getUsername());
        bindTileAvatar(holder, user);
        holder.чья = userId;
        /* Плитка могла получить другой рисователь (развернули, свернули,
           прокрутили). Дорожка тогда осталась привязанной к прежнему, и
           новый оставался чёрным — привязываем заново. */
        SurfaceViewRenderer прежний = videoViews.get(userId);
        if (прежний != null && прежний != holder.videoView) {
            VideoTrack ушедшая = boundVideoTracks.get(userId);
            if (ушедшая != null) {
                try { ушедшая.removeSink(прежний); } catch (Exception ignored) { }
            }
            setVideoTrackBound(userId, false);
        }
        videoViews.put(userId, holder.videoView);
        applyTileShape(holder, userId);

        holder.itemView.setOnClickListener(в -> переключитьРазворот(userId));

        boolean isCameraOn = cameraStates.getOrDefault(userId, false);

        // [НОВОЕ]: Проверяем, есть ли уже сохранённый трек (может прийти раньше, чем bind)
        // Пояснение: без этого видео не появляется, если трек пришёл до создания ячейки
        VideoTrack savedTrack = boundVideoTracks.get(userId);

        if (savedTrack != null && isCameraOn) {
            // Есть дорожка и камера включена — показываем картинку
            holder.videoView.setVisibility(View.VISIBLE);
            holder.noVideoText.setVisibility(View.GONE);

            // [НОВОЕ]: Если трек ещё не привязан к этому view — привязываем
            // Пояснение: view мог быть пересоздан (scroll, recycle), старый sink потерян
            if (!isVideoTrackBound(userId)) {
                attachSinkWithRetry(holder.videoView, userId, savedTrack, 0, 3);
            }
        } else {
            /* Камеры нет или она выключена — показываем лицо. Картинку
               стираем: иначе на плитке застывает последний кадр. */
            holder.videoView.clearImage();
            holder.videoView.setVisibility(View.GONE);
            holder.noVideoText.setVisibility(View.VISIBLE);
        }

        // Форсируем layout
        holder.videoView.requestLayout();
        holder.videoView.postInvalidate();

        // [ИЗМЕНЕНО]: Кнопка toggleCameraButton видна только для удалённых участников
        holder.toggleCameraButton.setVisibility(View.GONE);
    }

    // [ДОБАВЛЕНО]: Возвращает участника, пропуская текущего пользователя
    private User getFilteredParticipant(int position) {
        /* Себя больше не пропускаем: в группе своя картинка — такая же
           плитка, как у остальных, и места считаются подряд. */
        if (развёрнутый != null) {
            for (User человек : participants) {
                if (String.valueOf(человек.getId()).equals(развёрнутый)) return человек;
            }
        }
        if (position >= 0 && position < participants.size()) {
            return participants.get(position);
        }
        Log.e(TAG, "getFilteredParticipant: No participant found for position=" + position);
        return participants.get(0);
    }

    @Override
    public void onViewRecycled(@NonNull VideoViewHolder holder) {
        super.onViewRecycled(holder);
        int position = holder.getAdapterPosition();
        String кто = holder.чья;
        if (кто == null && position >= 0 && position < getItemCount()) {
            // Через getFilteredParticipant: при развёрнутой плитке место 0 —
            // это выбранный участник, а не первый в списке.
            кто = String.valueOf(getFilteredParticipant(position).getId());
        }
        if (кто != null) {
            String userId = кто;
            /* Гасим рисователь ИМЕННО этой плитки, а не запись в общем списке:
               к мигу возврата там мог оказаться уже новый — и, освобождая
               его, мы гасили живую картинку насмерть. */
            SurfaceViewRenderer videoView = holder.videoView;
            if (videoView != null) {
                VideoTrack track = boundVideoTracks.get(userId);
                if (track != null) {
                    track.removeSink(videoView);
                    Log.d(TAG, "Removed video track sink for userId: " + userId);
                    /* Дорожку помним. Прежде её забывали, и вернувшаяся плитка
                       (развернули, свернули, прокрутили) оставалась чёрной:
                       показывать было уже нечего. */
                }
                videoView.clearImage();
                /* Рисователь не гасим.
                   RecyclerView держит плитки в запасе и выдаёт те же самые.
                   Погашенный (release) заново уже не оживить — его оживляют
                   только при создании плитки, — и вернувшаяся из запаса
                   плитка оставалась чёрной, хотя дорожка к ней привязана.
                   Все рисователи гасятся разом в конце разговора. */
                boolean своя = videoViews.get(userId) == videoView;
                if (своя) {
                    videoViews.remove(userId);
                    setVideoViewInitialized(userId, false);
                    setVideoTrackBound(userId, false);
                }
                holder.isInitialized = false;
            }
            holder.чья = null;
        } else {
            Log.w(TAG, "Плитка вернулась, а чья — неизвестно: " + position);
        }
    }

    @Override
    public int getItemCount() {
        /* Себя тоже показываем плиткой — как в вебе и как в телеграме:
           уголок остаётся только для разговора вдвоём. */
        int count = participants.size();
        if (развёрнутый != null) {
            for (User человек : participants) {
                if (String.valueOf(человек.getId()).equals(развёрнутый)) return 1;
            }
        }
        Log.d(TAG, "getItemCount: total=" + participants.size() + ", excluding currentUserId=" + currentUserId + ", returning=" + count);
        return count;
    }

    public Map<String, SurfaceViewRenderer> getVideoViews() {
        return videoViews;
    }

    static class VideoViewHolder extends RecyclerView.ViewHolder {
        TextView usernameTextView;
        SurfaceViewRenderer videoView;
        /** Чья это плитка: место в списке после перестроения уже не спросишь. */
        String чья;
        View noVideoText;
        ImageView toggleCameraButton;
        ImageView tileAvatarImage;
        TextView tileAvatarText;
        View videoContainer;
        boolean isInitialized;

        VideoViewHolder(@NonNull View itemView) {
            super(itemView);
            usernameTextView = itemView.findViewById(R.id.username_text_view);
            videoView = itemView.findViewById(R.id.video_view);
            videoContainer = itemView.findViewById(R.id.video_container);
            noVideoText = itemView.findViewById(R.id.no_video_text);
            tileAvatarImage = itemView.findViewById(R.id.tile_avatar_image);
            tileAvatarText = itemView.findViewById(R.id.tile_avatar_text);
            toggleCameraButton = itemView.findViewById(R.id.toggle_camera_button);
            isInitialized = false;
            Log.d(TAG, "Created VideoViewHolder for videoView=" + (videoView != null ? videoView.toString() : "null"));
        }
    }

    /**
     * Снимок участника на плитке без видео.
     *
     * Прежде там был чёрный прямоугольник с надписью «No Video» — одинаковый
     * и у того, кто выключил камеру, и у того, кто ещё не ответил.
     */
    private void bindTileAvatar(VideoViewHolder holder, User user) {
        if (holder.tileAvatarText == null) return;
        String name = user.getUsername() != null ? user.getUsername() : "?";
        // Себя помечаем и здесь: эта подпись перекрывает заданную при привязке
        if (String.valueOf(user.getId()).equals(currentUserId)) name = name + " (you)";
        holder.tileAvatarText.setText(name.substring(0, 1).toUpperCase(java.util.Locale.getDefault()));
        holder.tileAvatarText.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(colorForName(name)));
        holder.tileAvatarText.setVisibility(View.VISIBLE);
        holder.tileAvatarImage.setImageDrawable(null);
        if (user.getAvatar() != null && !user.getAvatar().isEmpty()) {
            com.bumptech.glide.Glide.with(holder.itemView.getContext())
                    .load("https://unlimitedpossibilities12.org" + user.getAvatar())
                    .circleCrop()
                    .into(holder.tileAvatarImage);
            holder.tileAvatarText.setVisibility(View.GONE);
        }
        // Состояние пишем рядом с именем: отдельной строкой под снимком оно
        // не помещалось в плитку и обрезалось многоточием
        boolean joined = joinedUsers.contains(String.valueOf(user.getId()))
                || String.valueOf(user.getId()).equals(currentUserId);
        String label = joined
                ? name
                : name + " · " + holder.itemView.getContext().getString(R.string.call_participant_ringing);
        if (mutedUsers.contains(String.valueOf(user.getId()))) label = "🔇 " + label;
        holder.usernameTextView.setText(label);
    }

    /** Кто уже в разговоре — чтобы плитка не молчала о том, что человеку ещё звонит. */
    private java.util.Set<String> joinedUsers = java.util.Collections.emptySet();

    public void setJoinedUsers(java.util.Set<String> joined) {
        this.joinedUsers = joined != null ? joined : java.util.Collections.emptySet();
    }

    /** Кто выключил себе микрофон — об этом сообщает его телефон. */
    private java.util.Set<String> mutedUsers = java.util.Collections.emptySet();

    public void setMutedUsers(java.util.Set<String> muted) {
        this.mutedUsers = muted != null ? muted : java.util.Collections.emptySet();
        notifyDataSetChanged();
    }

    private int colorForName(String name) {
        int[] colors = {0xFF6366F1, 0xFF0D9488, 0xFF8B5CF6, 0xFF0EA5E9, 0xFFDB2777, 0xFF475569};
        int hash = 0;
        for (int i = 0; i < name.length(); i++) hash = hash * 31 + name.charAt(i);
        return colors[Math.abs(hash) % colors.length];
    }
}