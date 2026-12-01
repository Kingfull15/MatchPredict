package com.matchpredict.app.ui;

import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;

import androidx.lifecycle.LifecycleOwner;

import com.matchpredict.common.dto.LeagueInfo;

import java.util.List;

/** The league dropdown shared by the Leaderboard and Predict tabs. */
final class LeaguePicker {
    private LeaguePicker() {
    }

    static void bind(Spinner spinner, LifecycleOwner owner, MainViewModel model) {
        model.leagues.observe(owner, leagues -> {
            ArrayAdapter<String> adapter = new ArrayAdapter<>(spinner.getContext(),
                    android.R.layout.simple_spinner_item, MainViewModel.names(leagues));
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinner.setOnItemSelectedListener(null);
            spinner.setAdapter(adapter);
            spinner.setSelection(indexOf(leagues, model.selectedId()), false);
            spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    model.select(leagues.get(position).id);
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
        });
    }

    private static int indexOf(List<LeagueInfo> leagues, int id) {
        for (int i = 0; i < leagues.size(); i++) {
            if (leagues.get(i).id == id) {
                return i;
            }
        }
        return 0;
    }
}
