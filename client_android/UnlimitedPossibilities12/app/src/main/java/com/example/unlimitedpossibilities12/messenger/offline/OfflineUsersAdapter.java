package com.example.unlimitedpossibilities12.messenger.offline;

import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.CircleCrop;
import com.example.unlimitedpossibilities12.R;

import java.util.List;

/**
 * Адаптер для списка найденных устройств в оффлайн-режиме
 */
public class OfflineUsersAdapter extends RecyclerView.Adapter<OfflineUsersAdapter.ViewHolder> {

    private final List<NearbyUser> users;
    private final OnUserClickListener listener;
    private final OfflineAvatarStorage avatarStorage;

    public interface OnUserClickListener {
        void onUserClick(NearbyUser user);
    }

    public OfflineUsersAdapter(List<NearbyUser> users, OnUserClickListener listener, OfflineAvatarStorage avatarStorage) {
        this.users = users;
        this.listener = listener;
        this.avatarStorage = avatarStorage;
    }

    // Конструктор для обратной совместимости (если где-то используется без storage)
    public OfflineUsersAdapter(List<NearbyUser> users, OnUserClickListener listener) {
        this(users, listener, null);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_offline_user, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        NearbyUser user = users.get(position);

        /*
         * Под именем — человеческая подпись, а не технический номер.
         *
         * Прежде там стоял «ID: 53Z8» — для человека это пустой набор
         * знаков. Теперь говорим то, что ему важно: телефон рядом или
         * до него достают через чужой телефон.
         */
        String имя = user.getName();
        int черезСеть = имя.indexOf("via mesh");
        if (черезСеть >= 0) {
            String хвост = имя.substring(черезСеть);
            String прыжки = хвост.replaceAll("[^0-9]", "");
            holder.nameTextView.setText(имя.substring(0, черезСеть).replaceAll("[\\s·]+$", ""));
            holder.endpointTextView.setText(
                    прыжки.isEmpty() || "1".equals(прыжки)
                            ? "Through another phone"
                            : "Through " + прыжки + " phones");
        } else {
            holder.nameTextView.setText(имя);
            holder.endpointTextView.setText("Nearby");
        }

        // === ЗАГРУЗКА АВАТАРА ===
        loadAvatarIntoView(holder, user);

        holder.itemView.setOnClickListener(v -> listener.onUserClick(user));
    }

    private void loadAvatarIntoView(ViewHolder holder, NearbyUser user) {
        Uri avatarUri = user.getAvatarUri();

        // Если аватар уже есть в объекте — используем его
        if (avatarUri != null) {
            loadWithGlide(holder, avatarUri);
            return;
        }

        // Если аватара нет в объекте — пытаемся взять из хранилища
        if (avatarStorage != null) {
            // По ключу устройства, а не только по номеру соединения: номер
            // Nearby выдаёт заново каждую встречу.
            Uri savedUri = avatarStorage.найти(user.getEndpointId(),
                    NearbyManager.peerIdOf(user.getEndpointId()), user.getName());
            if (savedUri != null) {
                user.setAvatarUri(savedUri);           // кэшируем в объект
                loadWithGlide(holder, savedUri);
                return;
            }
        }

        // Снимка нет вовсе — кружок с первой буквой имени
        holder.avatarImageView.setImageDrawable(букваДля(user));
    }

    /** Кружок с первой буквой имени — тот же, что в переписках и звонках. */
    private android.graphics.drawable.Drawable букваДля(NearbyUser user) {
        String имя = user.getName() == null ? "" : user.getName().trim();
        String буква = имя.isEmpty() ? "?" : имя.substring(0, 1).toUpperCase();
        return new com.example.unlimitedpossibilities12.messenger.LetterAvatarDrawable(буква);
    }

    private void loadWithGlide(ViewHolder holder, Uri avatarUri) {
        Glide.with(holder.itemView.getContext())
                .load(avatarUri)
                .transform(new CircleCrop())
                .placeholder(R.drawable.default_avatar_offline)
                .error(R.drawable.default_avatar_offline)
                .into(holder.avatarImageView);
    }

    @Override
    public int getItemCount() {
        return users.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        ImageView avatarImageView;
        TextView nameTextView;
        TextView endpointTextView;

        ViewHolder(View itemView) {
            super(itemView);
            avatarImageView = itemView.findViewById(R.id.user_avatar);
            nameTextView = itemView.findViewById(R.id.user_name);
            endpointTextView = itemView.findViewById(R.id.user_endpoint);
        }
    }
}
