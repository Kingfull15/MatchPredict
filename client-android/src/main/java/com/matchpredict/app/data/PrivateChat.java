package com.matchpredict.app.data;

/** A private chat in the chat list, with its latest message. */
public final class PrivateChat {
    private final String chat;
    private final String peerName;
    private final String text;
    private final long sentAtMillis;

    public PrivateChat(String chat, String peerName, String text, long sentAtMillis) {
        this.chat = chat;
        this.peerName = peerName;
        this.text = text;
        this.sentAtMillis = sentAtMillis;
    }

    public String getChat() {
        return chat;
    }

    public String getPeerName() {
        return peerName;
    }

    public String getText() {
        return text;
    }

    public long getSentAtMillis() {
        return sentAtMillis;
    }

    public int peerId() {
        return Integer.parseInt(chat.substring(chat.indexOf(':') + 1));
    }
}
