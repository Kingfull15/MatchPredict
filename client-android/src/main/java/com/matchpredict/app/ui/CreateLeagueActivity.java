package com.matchpredict.app.ui;

import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;

import com.matchpredict.app.R;
import com.matchpredict.common.dto.CreateLeagueRequest;
import com.matchpredict.common.protocol.Competition;

import java.util.ArrayList;
import java.util.List;

public class CreateLeagueActivity extends BaseActivity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setScreen(R.layout.activity_create_league);
        TextView name = findViewById(R.id.name);
        View submit = findViewById(R.id.submit);

        SubmitViewModel model = new ViewModelProvider(this).get(SubmitViewModel.class);
        submit.setOnClickListener(v -> {
            List<String> competitions = new ArrayList<>();
            addIfChecked(competitions, R.id.cl, Competition.CHAMPIONS_LEAGUE);
            addIfChecked(competitions, R.id.pl, Competition.PREMIER_LEAGUE);
            addIfChecked(competitions, R.id.sa, Competition.SERIE_A);
            addIfChecked(competitions, R.id.pd, Competition.LA_LIGA);
            addIfChecked(competitions, R.id.bl1, Competition.BUNDESLIGA);
            addIfChecked(competitions, R.id.el, Competition.EUROPA_LEAGUE);
            addIfChecked(competitions, R.id.uecl, Competition.CONFERENCE_LEAGUE);
            CreateLeagueRequest request =
                    new CreateLeagueRequest(name.getText().toString(), competitions);
            model.submit(() -> repository().createLeague(request));
        });
        model.state().observe(this, state -> {
            submit.setEnabled(!state.busy);
            findViewById(R.id.progress).setVisibility(state.busy ? View.VISIBLE : View.INVISIBLE);
            findViewById(R.id.creating).setVisibility(state.busy ? View.VISIBLE : View.GONE);
            Texts.show(findViewById(R.id.error), state.error);
            if (state.done) {
                finish();
            }
        });
    }

    private void addIfChecked(List<String> competitions, int checkBox, String code) {
        if (((CheckBox) findViewById(checkBox)).isChecked()) {
            competitions.add(code);
        }
    }
}
