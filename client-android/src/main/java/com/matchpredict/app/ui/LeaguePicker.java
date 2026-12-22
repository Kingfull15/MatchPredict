package com.matchpredict.app.ui;

import androidx.lifecycle.LifecycleOwner;

import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.matchpredict.common.dto.LeagueInfo;

import java.util.List;

/** The league dropdown shared by the Leaderboard, Predict and Chat tabs. */
final class LeaguePicker {
    private LeaguePicker() {
    }

    static void bind(MaterialAutoCompleteTextView dropdown, LifecycleOwner owner, MainViewModel model) {
        model.leagues.observe(owner, leagues -> {
            dropdown.setSimpleItems(MainViewModel.names(leagues).toArray(new String[0]));
            if (!leagues.isEmpty()) {
                // false: show the name without opening the list or filtering the choices.
                dropdown.setText(leagues.get(indexOf(leagues, model.selectedId())).name, false);
            } else {
                dropdown.setText("", false);
            }
            dropdown.setOnItemClickListener((parent, view, position, id) ->
                    model.select(leagues.get(position).id));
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
