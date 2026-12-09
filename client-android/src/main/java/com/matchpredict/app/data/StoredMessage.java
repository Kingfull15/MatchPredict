package com.matchpredict.app.data;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;

/** One chat message as kept on this device. This is the only lasting copy of the history. */
@Entity(tableName = "messages", primaryKeys = {"owner", "chat", "fromUserId", "id"},
        indices = {@Index({"owner", "chat", "sentAtMillis"})})
public class StoredMessage {
    /** The user of this phone who the history belongs to. */
    public int owner;
    /** See {@link ChatKey}. */
    @NonNull
    public String chat = "";
    public int fromUserId;
    @NonNull
    public String id = "";
    public String fromName;
    /** The other person in a private chat, otherwise empty. */
    public String peerName;
    public String text;
    public long sentAtMillis;
}
