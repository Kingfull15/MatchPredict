package com.matchpredict.common.dto;

/**
 * A chat message. When sending, the client fills in the id (so a retry is not a second
 * message), the text and, for a private message, the recipient. The server fills in the rest.
 */
public class ChatMessage {
    public String id;
    public int fromUserId;
    public String fromName;
    /** 0 for the global and league chats. */
    public int toUserId;
    public String text;
    public long sentAtMillis;
}
