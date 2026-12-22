package com.matchpredict.app.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.matchpredict.app.R;
import com.matchpredict.app.data.ChatKey;
import com.matchpredict.app.data.StoredMessage;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.protocol.ChatRules;
import com.matchpredict.common.protocol.Json;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One chat: the history from this device, an input field and a Send button. */
public class ConversationActivity extends BaseActivity {
    static final String CHAT = "chat";
    static final String LEAGUE = "league";
    static final String TITLE = "title";
    static final String PEER = "peer";
    private static final long RECONNECT_MS = 5000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable keepAlive = this::connect;
    private ChatKey chat;
    private LeagueInfo league;
    private boolean visible;
    /** Reused when sending the same text again, so a retry cannot post it twice. */
    private String pendingId;
    private String pendingText;

    static String pack(LeagueInfo league) {
        return Json.write(league);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chat = (ChatKey) getIntent().getSerializableExtra(CHAT);
        String packed = getIntent().getStringExtra(LEAGUE);
        try {
            league = packed == null ? null : Json.MAPPER.readValue(packed, LeagueInfo.class);
        } catch (IOException e) {
            finish();
            return;
        }
        setScreen(R.layout.activity_conversation);
        ((TextView) findViewById(R.id.title)).setText(getIntent().getStringExtra(TITLE));
        findViewById(R.id.live_only).setVisibility(chat.isPrivate() ? View.GONE : View.VISIBLE);
        findViewById(R.id.back).setOnClickListener(v -> finish());

        RecyclerView list = findViewById(R.id.messages);
        LinearLayoutManager layout = new LinearLayoutManager(this);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        MessageAdapter adapter = new MessageAdapter(repository().userId());
        list.setAdapter(adapter);
        repository().messages(chat).observe(this, messages -> {
            adapter.show(messages);
            if (!messages.isEmpty()) {
                list.scrollToPosition(messages.size() - 1);
            }
        });

        EditText input = findViewById(R.id.input);
        View send = findViewById(R.id.send);
        send.setOnClickListener(v -> {
            String text = ChatRules.clean(input.getText().toString());
            if (text == null) {
                return;
            }
            if (!text.equals(pendingText)) {
                pendingText = text;
                pendingId = UUID.randomUUID().toString();
            }
            String id = pendingId;
            send.setEnabled(false);
            repository().run(() -> repository().send(chat, league,
                    chat.isPrivate() ? getIntent().getStringExtra(PEER) : "", id, text), (done, error) -> {
                send.setEnabled(true);
                if (error == null) {
                    pendingText = null;
                    input.setText("");
                } else if (!isDestroyed()) {
                    Toast.makeText(this, Texts.error(error), Toast.LENGTH_SHORT).show();
                }
            });
        });
        repository().loggedOut().observe(this, loggedOut -> {
            if (loggedOut) {
                restartAt(LoginActivity.class);
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        connect();
    }

    @Override
    protected void onStop() {
        visible = false;
        handler.removeCallbacks(keepAlive);
        super.onStop();
    }

    /** Messages arrive only while connected, so reconnect for as long as the chat is open. */
    private void connect() {
        handler.removeCallbacks(keepAlive);
        if (!visible || !repository().isLoggedIn()) {
            return;
        }
        repository().run(() -> repository().connect(chat, league), (done, error) -> {
            if (!visible) {
                return;
            }
            Texts.show(findViewById(R.id.banner), error == null ? 0 : Texts.error(error));
            handler.removeCallbacks(keepAlive);
            handler.postDelayed(keepAlive, RECONNECT_MS);
        });
    }

    private static final class MessageAdapter extends RecyclerView.Adapter<MessageAdapter.Row> {
        private static final DateTimeFormatter TIME =
                DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.of("Europe/Skopje"));

        static final class Row extends RecyclerView.ViewHolder {
            Row(View view) {
                super(view);
            }
        }

        private final int me;
        private List<StoredMessage> messages = new ArrayList<>();

        MessageAdapter(int me) {
            this.me = me;
        }

        void show(List<StoredMessage> values) {
            messages = values;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Row(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_message, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Row row, int position) {
            StoredMessage message = messages.get(position);
            View view = row.itemView;
            boolean mine = message.getFromUserId() == me;
            String time = TIME.format(Instant.ofEpochMilli(message.getSentAtMillis()));
            ((TextView) view.findViewById(R.id.meta)).setText(
                    view.getContext().getString(R.string.message_meta, message.getFromName(), time));
            ((TextView) view.findViewById(R.id.text)).setText(message.getText());
            view.setBackgroundColor(mine ? ContextCompat.getColor(view.getContext(), R.color.highlight) : 0);
        }

        @Override
        public int getItemCount() {
            return messages.size();
        }
    }
}
