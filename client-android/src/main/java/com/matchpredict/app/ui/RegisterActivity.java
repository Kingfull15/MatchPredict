package com.matchpredict.app.ui;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;

import com.matchpredict.app.R;

public class RegisterActivity extends BaseActivity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setScreen(R.layout.activity_register);
        TextView username = findViewById(R.id.username);
        TextView email = findViewById(R.id.email);
        TextView password = findViewById(R.id.password);
        View submit = findViewById(R.id.submit);

        SubmitViewModel model = new ViewModelProvider(this).get(SubmitViewModel.class);
        submit.setOnClickListener(v -> {
            String name = username.getText().toString().trim();
            String mail = email.getText().toString().trim();
            String secret = password.getText().toString();
            model.submit(() -> repository().register(name, mail, secret));
        });
        findViewById(R.id.other).setOnClickListener(v -> finish());
        model.state().observe(this, state -> {
            submit.setEnabled(!state.busy);
            findViewById(R.id.progress).setVisibility(state.busy ? View.VISIBLE : View.INVISIBLE);
            Texts.show(findViewById(R.id.error), state.error);
            if (state.done) {
                restartAt(MainActivity.class);
            }
        });
    }
}
