package com.example.unlimitedpossibilities12.messenger.offline;

import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.example.unlimitedpossibilities12.messenger.BubbleFooter;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.unlimitedpossibilities12.R;
import com.example.unlimitedpossibilities12.messenger.LocalTranslationBinder;
import com.example.unlimitedpossibilities12.messenger.PhotoBubble;
import com.example.unlimitedpossibilities12.messenger.SecretText;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class OfflineChatAdapter extends RecyclerView.Adapter<OfflineChatAdapter.ViewHolder> {

    private final List<OfflineMessage> messages;
    private final OnFileClickListener fileClickListener;
    private final OnMessageLongClickListener longClickListener;

    private final Uri partnerAvatarUri;   // ← Изменено: теперь просто Uri

    private static final SimpleDateFormat TIME_FORMAT =
            new SimpleDateFormat("HH:mm", Locale.getDefault());

    // MediaPlayer
    private MediaPlayer mediaPlayer;
    private ViewHolder currentlyPlayingHolder = null;
    private Uri currentlyPlayingUri = null;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable updateSeekBarRunnable;

    private static final DateTimeFormatter ДЕНЬ_ЭТОГО_ГОДА =
            DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH);
    private static final DateTimeFormatter ДЕНЬ_С_ГОДОМ =
            DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    /**
     * Просветы между репликами — как в обычной переписке.
     *
     * Подряд идущие от одного стоят почти вплотную (2dp), при смене
     * говорящего просвет больше (10dp): так видно, где кончилась одна
     * череда и началась другая. Половину просвета держит верхняя
     * строка, половину нижняя. Прежде в офлайне у всех был один и тот
     * же отступ, и череды сливались.
     */
    /** Над этой репликой стоит плашка с датой? */
    private boolean сПлашкойДня(int место) {
        LocalDate мой = деньРеплики(место);
        if (мой == null) return false;
        return место == 0 || !мой.equals(деньРеплики(место - 1));
    }

    private void развестиСтроки(View строка, int место) {
        if (строка == null || место < 0 || место >= messages.size()) return;
        boolean тотЖеСверху = место > 0
                && messages.get(место - 1).isMine() == messages.get(место).isMine();
        boolean тотЖеСнизу = место + 1 < messages.size()
                && messages.get(место + 1).isMine() == messages.get(место).isMine();
        float плотность = строка.getResources().getDisplayMetrics().density;
        int сверху = Math.round((тотЖеСверху ? 1 : 5) * плотность);
        /* Под плашкой с датой отступ ровно 10dp (его задаёт отступПодДатой),
           а сверху набиралось лишь поле строки да поле предыдущей — и дата
           сидела вплотную к тому, что над ней. Добираем до тех же 10dp. */
        if (сПлашкойДня(место)) {
            int полеПредыдущей = Math.round((тотЖеСверху ? 1 : 5) * плотность);
            сверху = Math.max(0, Math.round(10 * плотность) - полеПредыдущей);
        }
        int снизу = Math.round((тотЖеСнизу ? 1 : 5) * плотность);
        if (строка.getPaddingTop() != сверху || строка.getPaddingBottom() != снизу) {
            строка.setPadding(строка.getPaddingLeft(), сверху, строка.getPaddingRight(), снизу);
        }
    }

    /** День реплики по часам этого телефона или null, если метки нет. */
    private LocalDate деньРеплики(int место) {
        if (место < 0 || место >= messages.size()) return null;
        long метка = messages.get(место).getTimestamp();
        if (метка <= 0) return null;
        return Instant.ofEpochMilli(метка).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    /** Плашка с датой — над первой репликой дня, и отступ под ней. */
    private void плашкаДня(ViewHolder holder, int место) {
        TextView плашка = holder.daySeparator;
        if (плашка == null) return;
        LocalDate мой = деньРеплики(место);
        LocalDate прежний = место > 0 ? деньРеплики(место - 1) : null;
        if (мой == null || мой.equals(прежний)) {
            плашка.setVisibility(View.GONE);
        } else {
            LocalDate нынче = LocalDate.now();
            String подпись;
            if (мой.equals(нынче)) подпись = "Today";
            else if (мой.equals(нынче.minusDays(1))) подпись = "Yesterday";
            else подпись = мой.format(мой.getYear() == нынче.getYear() ? ДЕНЬ_ЭТОГО_ГОДА : ДЕНЬ_С_ГОДОМ);
            плашка.setText(подпись);
            плашка.setVisibility(View.VISIBLE);
        }
        отступПодДатой(holder, плашка.getVisibility() == View.VISIBLE);
    }

    /** Под плашкой отступ задаёт сам пузырь: её нижнее поле тут никто не слушает. */
    private void отступПодДатой(ViewHolder holder, boolean естьПлашка) {
        float плотность = holder.itemView.getResources().getDisplayMetrics().density;
        int отступ = естьПлашка ? Math.round(10 * плотность) : 0;
        View[] пузыри = { holder.outgoingBubble, holder.incomingBubble };
        for (View пузырь : пузыри) {
            if (пузырь == null) continue;
            if (!(пузырь.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) continue;
            ViewGroup.MarginLayoutParams мера = (ViewGroup.MarginLayoutParams) пузырь.getLayoutParams();
            if (мера.topMargin != отступ) {
                мера.topMargin = отступ;
                пузырь.setLayoutParams(мера);
            }
        }
    }

    /**
     * Прямой уголок у последней реплики череды — как в обычной переписке:
     * он будто указывает на говорящего. У своих прямым становится правый
     * нижний угол, у чужих — левый; у всех остальных реплик углы круглые.
     */
    private boolean последняяВЧереде(int position) {
        if (position < 0 || position >= messages.size()) return true;
        return position + 1 >= messages.size()
                || messages.get(position + 1).isMine() != messages.get(position).isMine();
    }

    private void уголокЧереды(ViewHolder holder, OfflineMessage message, int position) {
        boolean последняя = последняяВЧереде(position);
        View пузырь = message.isMine() ? holder.outgoingBubble : holder.incomingBubble;
        if (пузырь == null) return;
        if (message.isMine()) {
            пузырь.setBackgroundResource(последняя
                    ? R.drawable.bg_message_outgoing_last : R.drawable.bg_message_outgoing);
        } else {
            пузырь.setBackgroundResource(последняя
                    ? R.drawable.bg_message_incoming_last : R.drawable.bg_message_incoming);
        }
    }

    /**
     * Доставка своего сообщения — значками, как в обычной переписке:
     * часики (ждёт встречи), одна галочка (дошло до устройства),
     * две (собеседник увидел на экране).
     *
     * Две галочки прежде значили здесь «устройство получило», а в сетевой
     * переписке — «человек прочитал»: один и тот же значок обещал разное.
     * Теперь язык значков один и тот же везде.
     */
    private static void пометкаДоставки(ViewHolder holder, OfflineMessage m) {
        boolean ждёт = m.isMine() && m.getStatus() == OfflineMessage.STATUS_QUEUED;
        boolean дошло = m.isMine() && m.getStatus() == OfflineMessage.STATUS_READ;
        boolean ушло = m.isMine() && !ждёт && !дошло;
        if (holder.statusWaiting != null) holder.statusWaiting.setVisibility(ждёт ? View.VISIBLE : View.GONE);
        if (holder.statusSent != null) holder.statusSent.setVisibility(ушло ? View.VISIBLE : View.GONE);
        if (holder.statusDelivered != null) holder.statusDelivered.setVisibility(дошло ? View.VISIBLE : View.GONE);
    }
    private LocalTranslationBinder translationBinder; // перевод на устройстве (null = выключен)

    public void setTranslationBinder(LocalTranslationBinder binder) { this.translationBinder = binder; }

    public OfflineChatAdapter(List<OfflineMessage> messages,
                              OnFileClickListener fileClickListener,
                              OnMessageLongClickListener longClickListener,
                              Uri partnerAvatarUri) {   // ← упрощённый конструктор

        this.messages = messages;
        this.fileClickListener = fileClickListener;
        this.longClickListener = longClickListener;
        this.partnerAvatarUri = partnerAvatarUri;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_offline_message, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        OfflineMessage message = messages.get(position);

        if (message.isSystemMessage()) {
            holder.itemView.setVisibility(View.GONE);
            return;
        } else {
            holder.itemView.setVisibility(View.VISIBLE);
        }

        String time = TIME_FORMAT.format(new Date(message.getTimestamp()));

        // Полная очистка
        holder.outgoingBubble.setVisibility(View.GONE);
        holder.incomingBubble.setVisibility(View.GONE);
        holder.outgoingAudioLayout.setVisibility(View.GONE);
        holder.incomingAudioLayout.setVisibility(View.GONE);
        holder.outgoingImage.setVisibility(View.GONE);
        holder.incomingImage.setVisibility(View.GONE);
        holder.outgoingText.setVisibility(View.GONE);
        holder.incomingText.setVisibility(View.GONE);
        holder.outgoingCaption.setVisibility(View.GONE);
        holder.incomingCaption.setVisibility(View.GONE);
        holder.outgoingTranslation.setVisibility(View.GONE);
        holder.incomingTranslation.setVisibility(View.GONE);
        if (holder.outgoingUnavailable != null) holder.outgoingUnavailable.setVisibility(View.GONE);
        if (holder.incomingUnavailable != null) holder.incomingUnavailable.setVisibility(View.GONE);
        if (holder.outgoingFileRow != null) holder.outgoingFileRow.setVisibility(View.GONE);
        if (holder.incomingFileRow != null) holder.incomingFileRow.setVisibility(View.GONE);
        if (holder.outgoingVideoBadge != null) holder.outgoingVideoBadge.setVisibility(View.GONE);
        if (holder.incomingVideoBadge != null) holder.incomingVideoBadge.setVisibility(View.GONE);

        if (message.isMine()) {
            holder.outgoingBubble.setVisibility(View.VISIBLE);

            if (message.isAudio() && message.getFileUri() != null) {
                setupAudioHolder(holder, message, true);
                holder.outgoingTime.setText(time);
            } else if (message.isVideo() && message.getFileUri() != null) {
                setupVideoHolder(holder, message, true);
                holder.outgoingTime.setText(time);
            } else if (message.isImage() && message.getFileUri() != null) {
                setupImageHolder(holder, message, true);
                holder.outgoingTime.setText(time);
            } else if (message.isFile() && message.getFileUri() != null) {
                setupFileHolder(holder, message, true);
                holder.outgoingTime.setText(time);
            } else {
                // Текст может быть обёрткой {"text","translated","lang"} — перевод отправителя
                SecretText st = SecretText.parse(message.getText());
                holder.outgoingText.setVisibility(View.VISIBLE);
                holder.outgoingText.setText(st.text);
                holder.outgoingTime.setText(time);
                if (translationBinder != null) translationBinder.bind(holder.outgoingTranslation, message.getMessageId(), st);
            }
        } else {
            // Входящее сообщение
            holder.incomingBubble.setVisibility(View.VISIBLE);

            if (message.isAudio() && message.getFileUri() != null) {
                setupAudioHolder(holder, message, false);
                holder.incomingTime.setText(time);
            } else if (message.isVideo() && message.getFileUri() != null) {
                setupVideoHolder(holder, message, false);
                holder.incomingTime.setText(time);
            } else if (message.isImage() && message.getFileUri() != null) {
                setupImageHolder(holder, message, false);
                holder.incomingTime.setText(time);
            } else if (message.isFile() && message.getFileUri() != null) {
                setupFileHolder(holder, message, false);
                holder.incomingTime.setText(time);
            } else {
                SecretText st = SecretText.parse(message.getText());
                holder.incomingText.setVisibility(View.VISIBLE);
                holder.incomingText.setText(st.text);
                holder.incomingTime.setText(time);
                if (translationBinder != null) translationBinder.bind(holder.incomingTranslation, message.getMessageId(), st);
            }
        }

        снимокВоВсюШирину(holder, message);
        уголокЧереды(holder, message, position);
        пометкаДоставки(holder, message);
        подвалРядом(holder, message.isMine());
        развестиСтроки(holder.itemView, position);
        плашкаДня(holder, position);

        /*
         * Нажатия — как в обычной переписке: короткое открывает меню над
         * репликой, долгое начинает выбор нескольких. Пока выбор идёт, любое
         * нажатие только ставит и снимает отметку.
         */
        boolean служебное = message.isSystemMessage();
        holder.itemView.setOnLongClickListener(v -> {
            if (служебное) return true;
            if (выбор != null) { выбор.начать(message); return true; }
            if (longClickListener != null) longClickListener.onMessageLongClick(message, position);
            return true;
        });
        holder.itemView.setOnClickListener(v -> {
            if (служебное) return;
            if (выбор != null && выбор.идёт()) { выбор.переключить(message); return; }
            if (clickListener != null) clickListener.onMessageClick(message, position, v);
        });
        отметкаВыбора(holder, message);
    }

    /* ───── Выбор нескольких реплик ───── */

    public interface ВыборРеплик {
        void начать(OfflineMessage реплика);
        void переключить(OfflineMessage реплика);
        boolean идёт();
        boolean выбрано(OfflineMessage реплика);
    }

    private ВыборРеплик выбор;

    public void setВыбор(ВыборРеплик выбор) { this.выбор = выбор; }

    /**
     * Долгое нажатие по части пузыря — тот же выбор, что и по строке.
     *
     * Снимок и строка файла нажатие забирают себе, и до строки оно не
     * доходит: без этого по фотографии выбор было не начать.
     */
    private void долгоеВыбирает(View что, OfflineMessage message, int position) {
        if (что == null) return;
        что.setOnLongClickListener(v -> {
            if (message.isSystemMessage()) return true;
            if (выбор != null) { выбор.начать(message); return true; }
            if (longClickListener != null) longClickListener.onMessageLongClick(message, position);
            return true;
        });
    }

    /**
     * Долгое нажатие по волне уже начало выбор.
     *
     * Держим на уровне ленты, а не рядом с привязкой строки: начав выбор,
     * лента перерисовывает видимые строки, привязка делается заново, и
     * отметка «нажатие ушло в выбор» на ней терялась — отпускание пальца
     * считалось обычным касанием и тут же снимало только что поставленную
     * отметку.
     */
    private boolean волнаВзялаДолгим;

    /** Идёт ли выбор — чтобы и нажатия внутри пузыря вели себя смирно. */
    private boolean выборИдёт() { return выбор != null && выбор.идёт(); }

    /**
     * Кружок слева и подсветка строки.
     *
     * Свои реплики прижаты к правому краю и кружку не мешают, а входящие на
     * время выбора отходят правее — как в обычной переписке.
     */
    private void отметкаВыбора(ViewHolder holder, OfflineMessage message) {
        android.widget.ImageView кружок = holder.itemView.findViewById(R.id.select_mark);
        boolean идёт = выборИдёт();
        boolean отмечена = идёт && выбор.выбрано(message);
        if (кружок != null) {
            кружок.setVisibility(идёт && !message.isSystemMessage() ? View.VISIBLE : View.GONE);
            if (идёт) {
                кружок.setImageResource(отмечена
                        ? R.drawable.ic_select_circle_checked : R.drawable.ic_select_circle);
            }
        }
        float плотность = holder.itemView.getResources().getDisplayMetrics().density;
        /* Входящие отходят ровно на столько же, на сколько в обычной
           переписке: там к их отступу прибавляется сорок точек. */
        подвинуть(holder.incomingBubble, Math.round((идёт ? 45 : 5) * плотность));
        полосаВыделения(holder.itemView, отмечена);
        тонПузыря(holder.incomingBubble, !message.isMine() && отмечена);
    }

    /**
     * Пузырь полученного темнее полосы выделения и смотрится в ней дырой —
     * пока выбран, поднимаем и его тон. Так же сделано в обычной переписке.
     */
    private static void тонПузыря(View пузырь, boolean поднять) {
        if (пузырь == null || пузырь.getBackground() == null) return;
        android.graphics.drawable.Drawable фон = пузырь.getBackground().mutate();
        if (поднять) {
            фон.setTint(0xFF24344F);
        } else {
            фон.setTintList(null);
        }
        пузырь.setBackground(фон);
    }

    /**
     * Подсветка выбранной строки — тем же цветом, что и в обычной переписке.
     *
     * Плашку с датой полоса не закрашивает: начинается на середине просвета
     * под ней, иначе день посреди ленты оказался бы подсвечен вместе с
     * репликой.
     */
    private static void полосаВыделения(View строка, boolean выбрано) {
        if (строка == null) return;
        if (!выбрано) {
            строка.setBackground(null);
            return;
        }
        int сверху = 0;
        View дата = строка.findViewById(R.id.day_separator);
        if (дата != null && дата.getVisibility() == View.VISIBLE) {
            int высота = дата.getHeight();
            if (высота <= 0) {
                дата.measure(View.MeasureSpec.makeMeasureSpec(
                                Math.max(строка.getWidth(), строка.getResources()
                                        .getDisplayMetrics().widthPixels), View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                высота = дата.getMeasuredHeight();
            }
            сверху = строка.getPaddingTop() + высота
                    + Math.round(5 * строка.getResources().getDisplayMetrics().density);
        }
        /* Отступы такого фона Android принимает за отступы строки и
           переписывает ими наши — потому здесь он о них молчит. */
        строка.setBackground(new android.graphics.drawable.InsetDrawable(
                new android.graphics.drawable.ColorDrawable(0xFF1D2D4A), 0, сверху, 0, 0) {
            @Override
            public boolean getPadding(android.graphics.Rect отступы) {
                отступы.set(0, 0, 0, 0);
                return false;
            }
        });
    }

    private static void подвинуть(View что, int отступ) {
        if (что == null || !(что.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams мера = (ViewGroup.MarginLayoutParams) что.getLayoutParams();
        if (мера.getMarginStart() != отступ) {
            мера.setMarginStart(отступ);
            что.setLayoutParams(мера);
        }
    }

    /**
     * Время рядом с текстом, как в обычной переписке.
     *
     * Подвал лежит накладкой в правом нижнем углу пузыря, а к последней
     * строке дописывается хвост под его ширину — пока хвост влезает,
     * время стоит в одной строке с текстом. У пузыря со снимком, файлом
     * или голосовым хвост не помогает: там колонке добавляется запас
     * снизу, и время встаёт под содержимым.
     */
    /**
     * Снимок во всю ширину пузыря: поля в 12 точек обрезали бы фотографию
     * с боков, и выходила бы рамка. Подпись свои поля держит сама.
     */
    private void снимокВоВсюШирину(ViewHolder holder, OfflineMessage message) {
        boolean моё = message.isMine();
        View колонка = моё ? holder.outgoingColumn : holder.incomingColumn;
        ImageView снимок = моё ? holder.outgoingImage : holder.incomingImage;
        if (колонка == null) return;
        /* Ролик показываем тем же видом, что и снимок, и поля пузыря под
           ним снимаются так же: иначе кадр сидел в рамке. */
        boolean сФотографией = (message.isImage() || message.isVideo()) && снимок != null
                && снимок.getVisibility() == View.VISIBLE;
        float плотность = колонка.getResources().getDisplayMetrics().density;
        int поле = Math.round(12 * плотность);
        PhotoBubble.flushToEdges(колонка, сФотографией, false, поле,
                моё ? holder.outgoingUnavailable : holder.incomingUnavailable,
                моё ? holder.outgoingCaption : holder.incomingCaption,
                моё ? holder.outgoingText : holder.incomingText,
                моё ? holder.outgoingTranslation : holder.incomingTranslation);
    }

    private void подвалРядом(ViewHolder holder, boolean моё) {
        final View колонка = моё ? holder.outgoingColumn : holder.incomingColumn;
        final View подвал = моё ? holder.outgoingFooter : holder.incomingFooter;
        if (колонка == null || подвал == null) return;

        final float плотность = колонка.getResources().getDisplayMetrics().density;
        final int поле = (int) (12 * плотность);
        final int высотаПодвала = (int) (20 * плотность);

        ImageView снимок = моё ? holder.outgoingImage : holder.incomingImage;
        View звук = моё ? holder.outgoingAudioLayout : holder.incomingAudioLayout;
        boolean сВложением = (снимок != null && снимок.getVisibility() == View.VISIBLE)
                || (звук != null && звук.getVisibility() == View.VISIBLE);

        TextView текст = моё ? holder.outgoingText : holder.incomingText;
        TextView перевод = моё ? holder.outgoingTranslation : holder.incomingTranslation;
        final TextView последняя;
        if (перевод != null && перевод.getVisibility() == View.VISIBLE) последняя = перевод;
        else if (текст != null && текст.getVisibility() == View.VISIBLE
                && текст.getText() != null && текст.getText().length() > 0) последняя = текст;
        else последняя = null;

        BubbleFooter.keepTailOnly(последняя, текст, перевод);

        if (сВложением || последняя == null) {
            if (последняя != null) последняя.setText(BubbleFooter.stripTail(последняя.getText()));
            BubbleFooter.reserveBelow(колонка, !BubbleFooter.isEmpty(подвал), поле, высотаПодвала);
            return;
        }

        BubbleFooter.reserveBelow(колонка, false, поле, высотаПодвала);
        int свободно = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        подвал.measure(свободно, свободно);
        int ширина = подвал.getMeasuredWidth();
        if (ширина > 0) {
            BubbleFooter.applyTail(последняя, ширина + 12 * плотность);
        } else {
            подвал.post(() -> BubbleFooter.applyTail(последняя, подвал.getWidth() + 12 * плотность));
        }
    }

    // ==================== АУДИО ====================
    // (остальной код без изменений)
    private void setupAudioHolder(ViewHolder holder, OfflineMessage message, boolean isMine) {
        LinearLayout audioLayout = isMine ? holder.outgoingAudioLayout : holder.incomingAudioLayout;
        ImageView playButton = isMine ? holder.outgoingAudioPlay : holder.incomingAudioPlay;
        com.example.unlimitedpossibilities12.messenger.WaveformSeekBar seekBar =
                isMine ? holder.outgoingAudioSeekbar : holder.incomingAudioSeekbar;
        TextView durationTv = isMine ? holder.outgoingAudioDuration : holder.incomingAudioDuration;

        audioLayout.setVisibility(View.VISIBLE);
        playButton.setImageResource(R.drawable.ic_play);
        seekBar.setProgress(0);

        /* Волна записи — как в обычной переписке: у своих белая, у чужих
           бирюзовая, прослушанная часть ярче. Пока волна не посчитана,
           столбики ровные. */
        final Uri запись = message.getFileUri();
        seekBar.setWaveColors(isMine ? 0xFFFFFFFF : 0xFF67E8F9,
                isMine ? 0x66FFFFFF : 0xFF64748B);
        seekBar.setTag(R.id.outgoing_audio_seekbar, запись == null ? "" : запись.toString());
        seekBar.setLevels(запись == null ? null
                : com.example.unlimitedpossibilities12.messenger.Waveforms.cached(
                        holder.itemView.getContext(), запись.toString()));
        if (запись != null) {
            com.example.unlimitedpossibilities12.messenger.Waveforms.load(
                    holder.itemView.getContext(), запись, уровни -> {
                        if (запись.toString().equals(seekBar.getTag(R.id.outgoing_audio_seekbar))) {
                            seekBar.setLevels(уровни);
                        }
                    });
            длительность(holder.itemView.getContext(), запись, durationTv);
        } else {
            durationTv.setText("0:00");
        }

        /* Голосовое в обычной переписке выбору не мешает: пока идёт выбор,
           волна и кнопка не играют, а ставят и снимают отметку, а долгое
           нажатие по волне выбор начинает. Здесь волна забирала нажатие
           себе — вместо выбора запись перематывалась. */
        final int местоРеплики = holder.getAdapterPosition();
        final android.view.GestureDetector долгое = new android.view.GestureDetector(
                holder.itemView.getContext(),
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public void onLongPress(android.view.MotionEvent е) {
                        if (message.isSystemMessage()) return;
                        волнаВзялаДолгим = true;
                        if (выбор != null) выбор.начать(message);
                        else if (longClickListener != null) {
                            longClickListener.onMessageLongClick(message, местоРеплики);
                        }
                    }
                });
        seekBar.setOnTouchListener((в, событие) -> {
            int что = событие.getAction();
            if (что == android.view.MotionEvent.ACTION_DOWN) волнаВзялаДолгим = false;
            if (выборИдёт() && !волнаВзялаДолгим) {
                if (что == android.view.MotionEvent.ACTION_UP) выбор.переключить(message);
                return true;        // пока идёт выбор, запись не перематываем
            }
            долгое.onTouchEvent(событие);
            if (волнаВзялаДолгим) {
                в.setPressed(false);
                if (что == android.view.MotionEvent.ACTION_UP
                        || что == android.view.MotionEvent.ACTION_CANCEL) {
                    волнаВзялаДолгим = false;
                }
                return true;        // нажатие ушло в выбор, волне его не отдаём
            }
            return false;
        });

        playButton.setOnClickListener(v -> {
            if (выборИдёт()) { выбор.переключить(message); return; }
            if (mediaPlayer != null && currentlyPlayingUri != null &&
                    currentlyPlayingUri.equals(message.getFileUri())) {

                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.pause();
                    playButton.setImageResource(R.drawable.ic_play);
                } else {
                    mediaPlayer.start();
                    playButton.setImageResource(R.drawable.ic_pause);
                    startSeekBarUpdate(holder, seekBar, durationTv);
                }
            } else {
                playAudio(message.getFileUri(), holder, playButton, seekBar, durationTv);
            }
        });

        if (message.getFileUri() == null) {
            playButton.setEnabled(false);
        }
    }

    /** Длина записи: меряем раз на запись и запоминаем, как в обычной переписке. */
    private static final java.util.Map<String, Integer> ДЛИНЫ =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    private void длительность(android.content.Context где, Uri запись, TextView куда) {
        String ключ = запись.toString();
        Integer готовое = ДЛИНЫ.get(ключ);
        if (готовое != null) {
            куда.setText(formatDuration(готовое));
            return;
        }
        куда.setText("0:00");
        куда.setTag(ключ);
        final android.content.Context приложение = где.getApplicationContext();
        new Thread(() -> {
            int мс = 0;
            android.media.MediaMetadataRetriever щуп = new android.media.MediaMetadataRetriever();
            try {
                щуп.setDataSource(приложение, запись);
                String строка = щуп.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (строка != null) мс = Integer.parseInt(строка);
            } catch (Exception ignored) {
            } finally {
                try { щуп.release(); } catch (Exception ignored) {}
            }
            if (мс <= 0) return;
            ДЛИНЫ.put(ключ, мс);
            final int готово = мс;
            handler.post(() -> {
                if (ключ.equals(куда.getTag())) куда.setText(formatDuration(готово));
            });
        }).start();
    }

    private void playAudio(Uri uri, ViewHolder holder, ImageView playButton,
                           SeekBar seekBar, TextView durationTv) {
        releaseMediaPlayer();

        try {
            mediaPlayer = new MediaPlayer();

            if (uri.toString().startsWith("content://")) {
                mediaPlayer.setDataSource(holder.itemView.getContext(), uri);
            } else {
                mediaPlayer.setDataSource(uri.getPath());
            }

            mediaPlayer.prepareAsync();

            mediaPlayer.setOnPreparedListener(mp -> {
                currentlyPlayingHolder = holder;
                currentlyPlayingUri = uri;
                mp.start();
                playButton.setImageResource(R.drawable.ic_pause);
                seekBar.setMax(mp.getDuration());

                ДЛИНЫ.put(uri.toString(), mp.getDuration());
                durationTv.setText("0:00");

                startSeekBarUpdate(holder, seekBar, durationTv);
            });

            mediaPlayer.setOnCompletionListener(mp -> {
                playButton.setImageResource(R.drawable.ic_play);
                stopSeekBarUpdate();
                durationTv.setText(formatDuration(mp.getDuration()));
            });

            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                Log.e("Audio", "MediaPlayer error: " + what + ", " + extra);
                releaseMediaPlayer();
                playButton.setImageResource(R.drawable.ic_play);
                durationTv.setText("0:00");
                return true;
            });

        } catch (Exception e) {
            Log.e("Audio", "Error playing audio", e);
            Toast.makeText(holder.itemView.getContext(), "Failed to play audio", Toast.LENGTH_SHORT).show();
        }
    }

    private void startSeekBarUpdate(ViewHolder holder, SeekBar seekBar, TextView durationTv) {
        stopSeekBarUpdate();

        updateSeekBarRunnable = new Runnable() {
            @Override
            public void run() {
                if (mediaPlayer != null && mediaPlayer.isPlaying() && holder == currentlyPlayingHolder) {
                    int currentPos = mediaPlayer.getCurrentPosition();
                    seekBar.setProgress(currentPos);

                    /* Идёт запись — показываем прошедшее, как в обычной
                       переписке; дослушали — снова всю длину. */
                    durationTv.setText(formatDuration(currentPos));

                    handler.postDelayed(this, 200);
                }
            }
        };
        handler.post(updateSeekBarRunnable);
    }

    private void stopSeekBarUpdate() {
        if (updateSeekBarRunnable != null) {
            handler.removeCallbacks(updateSeekBarRunnable);
        }
    }

    private void releaseMediaPlayer() {
        stopSeekBarUpdate();
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                mediaPlayer.release();
            } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        currentlyPlayingHolder = null;
        currentlyPlayingUri = null;
    }

    private String formatDuration(int milliseconds) {
        if (milliseconds <= 0) return "0:00";
        int totalSeconds = milliseconds / 1000;
        int minutes = totalSeconds / 60;
        int seconds = totalSeconds % 60;
        return minutes + ":" + String.format(Locale.getDefault(), "%02d", seconds);
    }

    /**
     * Карточка снимка — как в обычной переписке.
     *
     * Ширина у всех снимков одна, высота по пропорциям (PhotoBubble), верх
     * скруглён по пузырю, низ прямой, поля пузыря под снимком снимаются,
     * чтобы не выходила рамка. Прежде здесь стоял квадрат 220dp с обрезкой по
     * центру: от вертикальной фотографии оставалась середина, а вокруг
     * шла полоса пузыря.
     */
    private void setupImageHolder(ViewHolder holder, OfflineMessage message, boolean isMine) {
        ImageView imageView = isMine ? holder.outgoingImage : holder.incomingImage;
        imageView.setVisibility(View.VISIBLE);
        imageView.setBackground(null);
        PhotoBubble.keepInShape(imageView);
        /* Размер задаём до загрузки, по заголовку файла: иначе строка берёт
           его уже на экране, и лента при прокрутке через снимки дёргается. */
        final int[] размерПоказа = PhotoBubble.sizeFor(imageView, message.getFileUri());
        /* Снимок лежит у верха пузыря, а срезан у пузыря нижний угол —
           повторять там нечего: низ снимка прямой, верх скруглён. */
        PhotoBubble.matchBubbleCorner(imageView, PhotoBubble.SQUARE_NONE);

        final TextView нечемПоказать = isMine ? holder.outgoingUnavailable : holder.incomingUnavailable;
        if (нечемПоказать != null) нечемПоказать.setVisibility(View.GONE);

        com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> загрузка =
                Glide.with(holder.itemView.getContext()).load(message.getFileUri());
        if (размерПоказа != null && размерПоказа[0] > 0 && размерПоказа[1] > 0) {
            /* Распаковываем сразу под размер показа: иначе первый проход через
               снимки разбирал их в натуральную величину прямо в кадре. */
            загрузка = загрузка.override(размерПоказа[0], размерПоказа[1])
                    .dontAnimate()
                    // Уменьшённый снимок держим и на диске: иначе после перезапуска
                    // первый проход снова разбирает полноразмерный
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE);
        }
        загрузка
                .listener(new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>() {
                    @Override
                    public boolean onLoadFailed(@androidx.annotation.Nullable com.bumptech.glide.load.engine.GlideException беда,
                                                Object модель,
                                                com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> куда,
                                                boolean первый) {
                        /* Файла больше нет — присланного до того, как мы стали
                           забирать файлы себе, или удалённого вручную. Пустой
                           прямоугольник на его месте ничего не объяснял. */
                        imageView.setVisibility(View.GONE);
                        if (нечемПоказать != null) нечемПоказать.setVisibility(View.VISIBLE);
                        снимокВоВсюШирину(holder, message);
                        подвалРядом(holder, isMine);
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(android.graphics.drawable.Drawable что, Object модель,
                                                   com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> куда,
                                                   com.bumptech.glide.load.DataSource откуда, boolean первый) {
                        return false;
                    }
                })
                .into(imageView);

        imageView.setOnClickListener(v -> {
            if (выборИдёт()) { выбор.переключить(message); return; }
            FullScreenImageOfflineActivity.open(holder.itemView.getContext(), message.getFileUri());
        });
        /* Долгое нажатие по самому снимку тоже начинает выбор: иначе снимок
           съедал его себе и открывался во весь экран. */
        долгоеВыбирает(imageView, message, holder.getAdapterPosition());
    }

    /**
     * Ролик — кадром с треугольником, как в сетевой переписке.
     *
     * Проигрыватель в строке списка не заводим: десяток строк — десяток
     * кодировщиков разом. Кадр берём из самого файла: он уже лежит на
     * устройстве, и заставку по сети гонять незачем. Нажали — открывается
     * во весь экран.
     */
    private void setupVideoHolder(ViewHolder holder, OfflineMessage message, boolean isMine) {
        ImageView кадр = isMine ? holder.outgoingImage : holder.incomingImage;
        ImageView треугольник = isMine ? holder.outgoingVideoBadge : holder.incomingVideoBadge;
        if (кадр == null) return;
        кадр.setVisibility(View.VISIBLE);
        кадр.setBackground(null);
        PhotoBubble.keepInShape(кадр);
        PhotoBubble.matchBubbleCorner(кадр, PhotoBubble.SQUARE_NONE);

        /* Рост задаём сами: запись экрана — кадр телефона целиком, и в
           полную высоту он занял бы пол-ленты. */
        android.view.ViewGroup.LayoutParams мера = кадр.getLayoutParams();
        мера.height = Math.round(240 * кадр.getContext().getResources().getDisplayMetrics().density);
        кадр.setLayoutParams(мера);
        кадр.setScaleType(ImageView.ScaleType.CENTER_CROP);

        com.bumptech.glide.Glide.with(кадр.getContext())
                .load(message.getFileUri())
                .placeholder(R.drawable.bg_message_image_placeholder)
                .into(кадр);

        if (треугольник != null) треугольник.setVisibility(View.VISIBLE);

        View.OnClickListener открыть = v -> {
            if (выборИдёт()) { выбор.переключить(message); return; }
            v.getContext().startActivity(new android.content.Intent(v.getContext(),
                    com.example.unlimitedpossibilities12.messenger.video.VideoPlayerActivity.class)
                    .putExtra(com.example.unlimitedpossibilities12.messenger.video.VideoPlayerActivity.АДРЕС,
                            message.getFileUri().toString()));
        };
        кадр.setOnClickListener(открыть);
        if (треугольник != null) треугольник.setOnClickListener(открыть);
        долгоеВыбирает(кадр, message, holder.getAdapterPosition());
    }

    /**
     * Обычный файл — строкой, как и положено вложению: значок на
     * подложке, имя и вес рядом. Прежде под него брали тот же вид, что
     * под снимок, и значок раздувался на весь пузырь, а имя шло под ним
     * в четыре строки.
     */
    private void setupFileHolder(ViewHolder holder, OfflineMessage message, boolean isMine) {
        View строка = isMine ? holder.outgoingFileRow : holder.incomingFileRow;
        TextView имя = isMine ? holder.outgoingFileName : holder.incomingFileName;
        TextView вес = isMine ? holder.outgoingFileSize : holder.incomingFileSize;
        if (строка == null || имя == null || вес == null) return;

        строка.setVisibility(View.VISIBLE);
        имя.setText(имяФайла(message));
        вес.setText("");
        размерФайла(holder.itemView.getContext(), message.getFileUri(), вес, имяФайла(message));

        if (fileClickListener != null) {
            строка.setOnClickListener(v -> {
                if (выборИдёт()) { выбор.переключить(message); return; }
                fileClickListener.onFileClick(
                        message.getFileUri(), имяФайла(message), message.getMimeType());
            });
        }
        долгоеВыбирает(строка, message, holder.getAdapterPosition());
    }

    /** Имя для показа: присланное собеседником, иначе из самой ссылки. */
    private static String имяФайла(OfflineMessage message) {
        if (message.getFileName() != null && !message.getFileName().isEmpty()) {
            return message.getFileName();
        }
        Uri ссылка = message.getFileUri();
        if (ссылка == null) return "[File]";
        String последний = ссылка.getLastPathSegment();
        return последний == null ? "[File]" : последний;
    }

    private static final java.util.Map<String, Long> ВЕСА =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    /** Вес файла: меряем раз и запоминаем — на каждой перерисовке незачем. */
    private void размерФайла(android.content.Context где, Uri файл, TextView куда, String имя) {
        if (файл == null) return;
        String ключ = файл.toString();
        Long готовый = ВЕСА.get(ключ);
        if (готовый != null) {
            куда.setText(весИВид(готовый, имя));
            return;
        }
        куда.setTag(ключ);
        final android.content.Context приложение = где.getApplicationContext();
        new Thread(() -> {
            long сколько = -1;
            try {
                if ("file".equals(файл.getScheme()) && файл.getPath() != null) {
                    сколько = new java.io.File(файл.getPath()).length();
                } else {
                    try (android.database.Cursor к = приложение.getContentResolver().query(
                            файл, new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
                        if (к != null && к.moveToFirst() && !к.isNull(0)) сколько = к.getLong(0);
                    }
                }
            } catch (Exception ignored) {
            }
            if (сколько < 0) return;
            ВЕСА.put(ключ, сколько);
            final long готово = сколько;
            handler.post(() -> {
                if (ключ.equals(куда.getTag())) куда.setText(весИВид(готово, имя));
            });
        }).start();
    }

    /** «1.3 MB · PDF»: вес и чем открывать — в одну строку. */
    private static String весИВид(long байт, String имя) {
        String вид = "";
        int точка = имя == null ? -1 : имя.lastIndexOf('.');
        if (точка > 0 && точка < имя.length() - 1 && имя.length() - точка <= 6) {
            вид = " · " + имя.substring(точка + 1).toUpperCase(Locale.US);
        }
        return человечно(байт) + вид;
    }

    private static String человечно(long байт) {
        if (байт < 1024) return байт + " B";
        if (байт < 1024 * 1024) return String.format(Locale.US, "%.0f KB", байт / 1024f);
        return String.format(Locale.US, "%.1f MB", байт / (1024f * 1024f));
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    // ====================== ViewHolder ======================
    static class ViewHolder extends RecyclerView.ViewHolder {
        // ... твой текущий ViewHolder без изменений ...
        View outgoingBubble, incomingBubble;
        TextView daySeparator;                 // плашка с датой над первой репликой дня
        View outgoingColumn, incomingColumn;   // содержимое пузыря
        View outgoingFooter, incomingFooter;   // время и галочки накладкой

        TextView outgoingText, outgoingTime, outgoingCaption;
        TextView incomingText, incomingTime, incomingCaption;
        TextView outgoingTranslation, incomingTranslation; // перевод на устройстве
        TextView outgoingUnavailable, incomingUnavailable;  // «файла больше нет»
        View outgoingFileRow, incomingFileRow;              // обычный файл: значок, имя, вес
        ImageView outgoingFileIcon, incomingFileIcon;
        TextView outgoingFileName, incomingFileName;
        TextView outgoingFileSize, incomingFileSize;

        ImageView outgoingImage, incomingImage;
        ImageView outgoingVideoBadge, incomingVideoBadge;   // треугольник поверх кадра
        ImageView statusWaiting, statusSent, statusDelivered;   // доставка своего сообщения

        LinearLayout outgoingAudioLayout, incomingAudioLayout;
        ImageView outgoingAudioPlay, incomingAudioPlay;
        com.example.unlimitedpossibilities12.messenger.WaveformSeekBar outgoingAudioSeekbar, incomingAudioSeekbar;
        TextView outgoingAudioDuration, incomingAudioDuration;

        ViewHolder(View itemView) {
            super(itemView);
            outgoingBubble = itemView.findViewById(R.id.bubble_outgoing);
            incomingBubble = itemView.findViewById(R.id.bubble_incoming);
            daySeparator = itemView.findViewById(R.id.day_separator);
            outgoingColumn = itemView.findViewById(R.id.outgoing_column);
            incomingColumn = itemView.findViewById(R.id.incoming_column);
            outgoingFooter = itemView.findViewById(R.id.footer_out);
            incomingFooter = itemView.findViewById(R.id.footer_in);

            outgoingText = itemView.findViewById(R.id.message_text);
            outgoingTime = itemView.findViewById(R.id.message_time);
            outgoingCaption = itemView.findViewById(R.id.message_caption_out);
            outgoingTranslation = itemView.findViewById(R.id.message_translation_out);
            incomingTranslation = itemView.findViewById(R.id.message_translation_in);

            incomingText = itemView.findViewById(R.id.message_text_in);
            incomingTime = itemView.findViewById(R.id.message_time_in);
            incomingCaption = itemView.findViewById(R.id.message_caption_in);
            outgoingUnavailable = itemView.findViewById(R.id.unavailable_out);
            incomingUnavailable = itemView.findViewById(R.id.unavailable_in);
            outgoingFileRow = itemView.findViewById(R.id.file_row_out);
            incomingFileRow = itemView.findViewById(R.id.file_row_in);
            outgoingFileIcon = itemView.findViewById(R.id.file_icon_out);
            incomingFileIcon = itemView.findViewById(R.id.file_icon_in);
            outgoingFileName = itemView.findViewById(R.id.file_name_out);
            incomingFileName = itemView.findViewById(R.id.file_name_in);
            outgoingFileSize = itemView.findViewById(R.id.file_size_out);
            incomingFileSize = itemView.findViewById(R.id.file_size_in);

            statusWaiting = itemView.findViewById(R.id.status_waiting);
            statusSent = itemView.findViewById(R.id.status_sent);
            statusDelivered = itemView.findViewById(R.id.status_delivered);

            outgoingImage = itemView.findViewById(R.id.outgoing_image);
            incomingImage = itemView.findViewById(R.id.incoming_image);
            outgoingVideoBadge = itemView.findViewById(R.id.outgoing_video_badge);
            incomingVideoBadge = itemView.findViewById(R.id.incoming_video_badge);

            outgoingAudioLayout = itemView.findViewById(R.id.outgoing_audio_layout);
            incomingAudioLayout = itemView.findViewById(R.id.incoming_audio_layout);

            outgoingAudioPlay = itemView.findViewById(R.id.outgoing_audio_play);
            incomingAudioPlay = itemView.findViewById(R.id.incoming_audio_play);

            outgoingAudioSeekbar = itemView.findViewById(R.id.outgoing_audio_seekbar);
            incomingAudioSeekbar = itemView.findViewById(R.id.incoming_audio_seekbar);

            outgoingAudioDuration = itemView.findViewById(R.id.outgoing_audio_duration);
            incomingAudioDuration = itemView.findViewById(R.id.incoming_audio_duration);
        }
    }

    // Интерфейсы
    public interface OnFileClickListener {
        void onFileClick(Uri fileUri, String fileName, String mimeType);
    }

    /** Короткое нажатие по реплике — меню над ней. */
    public interface OnMessageClickListener {
        void onMessageClick(OfflineMessage message, int position, View откуда);
    }

    private OnMessageClickListener clickListener;

    public void setMessageClickListener(OnMessageClickListener listener) {
        this.clickListener = listener;
    }

    public interface OnMessageLongClickListener {
        void onMessageLongClick(OfflineMessage message, int position);
    }

    public void releasePlayer() {
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                mediaPlayer.release();
            } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        currentlyPlayingHolder = null;
        currentlyPlayingUri = null;
    }
}
