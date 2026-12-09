package com.matchpredict.common.protocol;

/** Limits shared by the servers and the app. */
public final class ChatRules {
    public static final int MAX_TEXT = 1000;
    public static final int MAX_ID = 64;

    private ChatRules() {
    }

    /** The trimmed text, or null if it cannot be sent. */
    public static String clean(String text) {
        String value = text == null ? "" : text.trim();
        return value.isEmpty() || value.length() > MAX_TEXT ? null : value;
    }

    public static boolean validId(String id) {
        return id != null && !id.isEmpty() && id.length() <= MAX_ID;
    }
}
