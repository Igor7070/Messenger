package com.example.unlimitedpossibilities12.messenger.offline;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.unlimitedpossibilities12.R;

import java.util.List;

public class OfflineRecentChatsAdapter extends RecyclerView.Adapter<OfflineRecentChatsAdapter.ViewHolder> {

    private final List<OfflineRecentChats.RecentChat> chats;
    private final OnRecentChatClickListener listener;

    public interface OnRecentChatClickListener {
        void onRecentChatClick(OfflineRecentChats.RecentChat chat);
        /** Долгое нажатие — меню удаления. */
        default void onRecentChatLongClick(OfflineRecentChats.RecentChat chat) {}
    }

    /** Умеет сказать, достаём ли мы сейчас до этого человека. */
    public interface Досягаемость {
        boolean рядомЛи(OfflineRecentChats.RecentChat чат);
    }

    private Досягаемость досягаемость;

    public OfflineRecentChatsAdapter(List<OfflineRecentChats.RecentChat> chats, OnRecentChatClickListener listener) {
        this.chats = chats;
        this.listener = listener;
    }

    public void знатьПроДосягаемость(Досягаемость кто) {
        this.досягаемость = кто;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_recent_chat, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        OfflineRecentChats.RecentChat chat = chats.get(position);
        holder.nameText.setText(chat.name);
        /*
         * Под именем — есть ли с кем говорить прямо сейчас.
         *
         * Прежде строка молчала, и человек жал на запись, не зная,
         * рядом ли собеседник: если его нет, остаётся только ждать
         * отказа в соединении.
         */
        if (holder.avatar != null) {
            /* Кружок с буквой — такой же, как в списке найденных рядом */
            String имя = chat.name == null ? "" : chat.name.trim();
            String буква = имя.isEmpty() ? "?" : имя.substring(0, 1).toUpperCase();
            holder.avatar.setImageDrawable(
                    new com.example.unlimitedpossibilities12.messenger.LetterAvatarDrawable(буква));
        }
        if (holder.stateText != null) {
            boolean рядом = досягаемость != null && досягаемость.рядомЛи(chat);
            holder.stateText.setText(рядом ? "Nearby" : "Out of range");
            holder.stateText.setTextColor(рядом ? 0xFF67E8F9 : 0xFF94A3B8);
        }
        holder.itemView.setOnClickListener(v -> listener.onRecentChatClick(chat));
        holder.itemView.setOnLongClickListener(v -> { listener.onRecentChatLongClick(chat); return true; });
    }

    @Override
    public int getItemCount() {
        return chats.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView nameText;
        TextView stateText;
        android.widget.ImageView avatar;

        ViewHolder(View itemView) {
            super(itemView);
            nameText = itemView.findViewById(R.id.recent_chat_name);
            stateText = itemView.findViewById(R.id.recent_chat_state);
            avatar = itemView.findViewById(R.id.recent_chat_avatar);
        }
    }
}
