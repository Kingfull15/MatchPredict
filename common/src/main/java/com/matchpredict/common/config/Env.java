package com.matchpredict.common.config;

/** Configuration from environment variables, with local development defaults. */
public final class Env {
    private Env() {
    }

    public static String get(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    public static int getInt(String name, int fallback) {
        return Integer.parseInt(get(name, Integer.toString(fallback)));
    }

    public static String require(String name) {
        String value = get(name, null);
        if (value == null) {
            throw new IllegalStateException("Missing environment variable " + name);
        }
        return value;
    }
}
