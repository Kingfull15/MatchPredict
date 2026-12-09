package com.matchpredict.app.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Keeps the session token encrypted with a key that never leaves the Android Keystore. */
public class TokenStore {
    private static final String TAG = "TokenStore";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "session_token";
    private static final String CIPHER = "AES/GCM/NoPadding";

    private final SharedPreferences preferences;

    public TokenStore(Context context) {
        preferences = context.getSharedPreferences("session", Context.MODE_PRIVATE);
    }

    public synchronized void save(String token, String username, int userId) {
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            preferences.edit()
                    .putString("token", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                    .putString("username", username)
                    .putInt("userId", userId)
                    .apply();
        } catch (GeneralSecurityException | IOException e) {
            // The user stays logged in only until the app is closed.
            Log.w(TAG, "Could not store the session", e);
        }
    }

    /** The saved token, or null if there is none or it cannot be decrypted. */
    public synchronized String token() {
        String encrypted = preferences.getString("token", null);
        String iv = preferences.getString("iv", null);
        if (encrypted == null || iv == null) {
            return null;
        }
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
            Log.w(TAG, "Could not read the session", e);
            clear();
            return null;
        }
    }

    public String username() {
        return preferences.getString("username", "");
    }

    public int userId() {
        return preferences.getInt("userId", 0);
    }

    public void saveUserId(int userId) {
        preferences.edit().putInt("userId", userId).apply();
    }

    public synchronized void clear() {
        preferences.edit().clear().apply();
    }

    private SecretKey key() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(KEYSTORE);
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null) {
            return existing;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }
}
