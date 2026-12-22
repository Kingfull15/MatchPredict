package com.matchpredict.app.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.Index;

/** One chat message as kept on this device. This is the only lasting copy of the history. */
@Entity(tableName = "messages", primaryKeys = {"owner", "chat", "fromUserId", "id"},
        indices = {@Index({"owner", "chat", "sentAtMillis"})})
public final class StoredMessage {
    private final int owner;
    @NonNull
    private final String chat;
    private final int fromUserId;
    @NonNull
    private final String id;
    private final String fromName;
    private final String peerName;
    private final String text;
    private final long sentAtMillis;

    public StoredMessage(int owner, @NonNull String chat, int fromUserId, @NonNull String id,
                         @Nullable String fromName, @Nullable String peerName, @Nullable String text,
                         long sentAtMillis) {
        this.owner = owner;
        this.chat = chat;
        this.fromUserId = fromUserId;
        this.id = id;
        this.fromName = fromName;
        this.peerName = peerName;
        this.text = text;
        this.sentAtMillis = sentAtMillis;
    }

    /** The user of this phone who the history belongs to. */
    public int getOwner() {
        return owner;
    }

    /** See {@link ChatKey}. */
    @NonNull
    public String getChat() {
        return chat;
    }

    public int getFromUserId() {
        return fromUserId;
    }

    @NonNull
    public String getId() {
        return id;
    }

    public String getFromName() {
        return fromName;
    }

    /** The other person in a private chat, otherwise empty. */
    public String getPeerName() {
        return peerName;
    }

    public String getText() {
        return text;
    }

    public long getSentAtMillis() {
        return sentAtMillis;
    }
}
