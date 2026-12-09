package com.matchpredict.app.data;

import java.io.Serializable;

/** Which chat: global, a league's public room, or a private one inside a league. */
public final class ChatKey implements Serializable {
    /** 0 for the global chat. */
    public final int leagueId;
    /** 0 unless the chat is private. */
    public final int peerId;

    private ChatKey(int leagueId, int peerId) {
        this.leagueId = leagueId;
        this.peerId = peerId;
    }

    public static ChatKey global() {
        return new ChatKey(0, 0);
    }

    public static ChatKey league(int leagueId) {
        return new ChatKey(leagueId, 0);
    }

    public static ChatKey privateChat(int leagueId, int peerId) {
        return new ChatKey(leagueId, peerId);
    }

    public boolean isGlobal() {
        return leagueId == 0;
    }

    public boolean isPrivate() {
        return peerId != 0;
    }

    public String value() {
        if (isGlobal()) {
            return "G";
        }
        return isPrivate() ? privatePrefix(leagueId) + peerId : "L" + leagueId;
    }

    static String privatePrefix(int leagueId) {
        return "P" + leagueId + ":";
    }
}
