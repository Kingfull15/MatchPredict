package com.matchpredict.app;

import android.app.Application;

import com.matchpredict.app.data.ChatDatabase;
import com.matchpredict.app.data.Repository;
import com.matchpredict.app.data.TokenStore;

public class MatchPredictApp extends Application {
    private Repository repository;

    @Override
    public void onCreate() {
        super.onCreate();
        repository = new Repository(new TokenStore(this), ChatDatabase.open(this).chats(),
                BuildConfig.SERVER_HOST, BuildConfig.SERVER_PORT);
    }

    public Repository repository() {
        return repository;
    }
}
