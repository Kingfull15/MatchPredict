package com.matchpredict.app;

import android.app.Application;
import android.content.SharedPreferences;

import com.matchpredict.app.data.ChatDatabase;
import com.matchpredict.app.data.Repository;
import com.matchpredict.app.data.TokenStore;

public class MatchPredictApp extends Application {
    private Repository repository;

    @Override
    public void onCreate() {
        super.onCreate();
        repository = new Repository(new TokenStore(this), ChatDatabase.open(this).chats(),
                savedServerHost(), BuildConfig.SERVER_PORT);
    }

    /** Debug builds can point at another server without being rebuilt. */
    public void changeServerHost(String host) {
        String chosen = host.isEmpty() ? BuildConfig.SERVER_HOST : host;
        settings().edit().putString("serverHost", chosen).apply();
        repository.setServerHost(chosen);
    }

    private String savedServerHost() {
        return BuildConfig.DEBUG
                ? settings().getString("serverHost", BuildConfig.SERVER_HOST)
                : BuildConfig.SERVER_HOST;
    }

    // Kept apart from the session, which is wiped on logout.
    private SharedPreferences settings() {
        return getSharedPreferences("settings", MODE_PRIVATE);
    }

    public Repository repository() {
        return repository;
    }
}
