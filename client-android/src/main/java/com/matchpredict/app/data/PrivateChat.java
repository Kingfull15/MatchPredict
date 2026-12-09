package com.matchpredict.app.data;

/** A private chat in the chat list, with its latest message. */
public class PrivateChat {
    public String chat;
    public String peerName;
    public String text;
    public long sentAtMillis;

    public int peerId() {
        return Integer.parseInt(chat.substring(chat.indexOf(':') + 1));
    }
}
