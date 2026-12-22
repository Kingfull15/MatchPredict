package com.matchpredict.common.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A chat message. It cannot be changed once created. When sending, the client supplies the id
 * (so a retry is not a second message), the text and, for a private message, the recipient; the
 * server builds the real message from those with the sender and the time filled in.
 */
public final class ChatMessage {
    private final String id;
    private final int fromUserId;
    private final String fromName;
    private final int toUserId;
    private final String text;
    private final long sentAtMillis;

    @JsonCreator
    public ChatMessage(@JsonProperty("id") String id,
                       @JsonProperty("fromUserId") int fromUserId,
                       @JsonProperty("fromName") String fromName,
                       @JsonProperty("toUserId") int toUserId,
                       @JsonProperty("text") String text,
                       @JsonProperty("sentAtMillis") long sentAtMillis) {
        this.id = id;
        this.fromUserId = fromUserId;
        this.fromName = fromName;
        this.toUserId = toUserId;
        this.text = text;
        this.sentAtMillis = sentAtMillis;
    }

    /** A message as the client sends it: the server fills in the sender and the time. */
    public static ChatMessage request(String id, int toUserId, String text) {
        return new ChatMessage(id, 0, null, toUserId, text, 0);
    }

    public String getId() {
        return id;
    }

    public int getFromUserId() {
        return fromUserId;
    }

    public String getFromName() {
        return fromName;
    }

    /** 0 for the global and league chats. */
    public int getToUserId() {
        return toUserId;
    }

    public String getText() {
        return text;
    }

    public long getSentAtMillis() {
        return sentAtMillis;
    }
}
