package com.matchpredict.app.ui;

import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.matchpredict.app.R;

/** The shell from the general layout: a content area above four buttons. */
public class MainActivity extends BaseActivity {
    private MainViewModel model;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!repository().isLoggedIn()) {
            restartAt(LoginActivity.class);
            return;
        }
        setScreen(R.layout.activity_main);
        askForLocalNetwork();
        model = new ViewModelProvider(this).get(MainViewModel.class);

        BottomNavigationView navigation = findViewById(R.id.bottom_nav);
        navigation.setOnItemSelectedListener(item -> {
            show(item.getItemId());
            return true;
        });
        navigation.setOnItemReselectedListener(item -> model.refresh());
        if (savedInstanceState == null) {
            show(R.id.nav_leaderboard); // The default tab.
        }

        repository().changes().observe(this, tick -> model.refresh());
        repository().loggedOut().observe(this, loggedOut -> {
            if (loggedOut) {
                restartAt(LoginActivity.class);
            }
        });
        model.problem().observe(this, text -> Texts.show(findViewById(R.id.banner), text));
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (model != null) {
            model.setVisible(true);
        }
    }

    @Override
    protected void onStop() {
        if (model != null) {
            model.setVisible(false);
        }
        super.onStop();
    }

    private void show(int item) {
        Fragment fragment;
        if (item == R.id.nav_predict) {
            fragment = new PredictFragment();
        } else if (item == R.id.nav_league) {
            fragment = new LeagueFragment();
        } else if (item == R.id.nav_chat) {
            fragment = new ChatFragment();
        } else {
            fragment = new LeaderboardFragment();
        }
        getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commit();
    }
}
