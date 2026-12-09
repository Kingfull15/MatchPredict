package com.matchpredict.common.config;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** The secret that Server 1 and Server 2 share. */
public final class Secrets {
    /** Only accepted while a server listens on this machine alone. */
    public static final String DEVELOPMENT = "development-only-secret";
    private static final int MIN_LENGTH = 16;

    private Secrets() {
    }

    /** SERVER_SECRET from the environment. Refuses a weak one if others could reach the server. */
    public static String server(String bindAddresses) throws UnknownHostException {
        String secret = Env.get("SERVER_SECRET", DEVELOPMENT);
        for (String address : bindAddresses.split(",")) {
            boolean local = InetAddress.getByName(address.trim()).isLoopbackAddress();
            if (!local && (secret.equals(DEVELOPMENT) || secret.length() < MIN_LENGTH)) {
                throw new IllegalStateException("Set SERVER_SECRET (at least " + MIN_LENGTH
                        + " characters) before listening on " + address.trim());
            }
        }
        return secret;
    }

    /** Compares in constant time. */
    public static boolean matches(String expected, String given) {
        return expected != null && given != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }
}
