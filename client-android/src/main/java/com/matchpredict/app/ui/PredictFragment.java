package com.matchpredict.app.ui;

import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.matchpredict.app.R;
import com.matchpredict.common.dto.DayMatch;
import com.matchpredict.common.dto.DayView;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.PlayerPrediction;
import com.matchpredict.common.dto.Prediction;
import com.matchpredict.common.dto.SavePredictionsRequest;
import com.matchpredict.common.protocol.Json;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class PredictFragment extends Fragment {
    /** All match times are shown in the time zone the match days are defined in. */
    private static final DateTimeFormatter KICKOFF =
            DateTimeFormatter.ofPattern("EEE d MMM, HH:mm").withZone(ZoneId.of("Europe/Skopje"));

    private MainViewModel model;
    private TextView banner;
    private TextView empty;
    private ViewGroup list;
    private View save;
    private CountDownTimer countdown;
    private String shown;

    public PredictFragment() {
        super(R.layout.fragment_predict);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        model = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        banner = view.findViewById(R.id.lock_banner);
        empty = view.findViewById(R.id.empty);
        list = view.findViewById(R.id.matches);
        save = view.findViewById(R.id.save);
        shown = null;
        LeaguePicker.bind(view.findViewById(R.id.league_spinner), getViewLifecycleOwner(), model);

        model.leagues.observe(getViewLifecycleOwner(), leagues -> {
            if (leagues.isEmpty()) {
                Texts.show(empty, R.string.no_leagues);
            }
        });
        model.day.observe(getViewLifecycleOwner(), this::render);
    }

    @Override
    public void onDestroyView() {
        stopCountdown();
        super.onDestroyView();
    }

    private void render(MainViewModel.OfLeague<DayView> day) {
        if (day == null || day.value.matchDayId == null) {
            clear();
            if (day != null) {
                Texts.show(empty, R.string.no_matches);
            }
            return;
        }
        DayView view = day.value;
        startCountdown(view);
        // Rebuilding the rows would close the keyboard, so only do it when something differs.
        long serverTime = view.serverTimeMillis;
        view.serverTimeMillis = 0;
        String fingerprint = day.league.id + Json.write(view);
        view.serverTimeMillis = serverTime;
        if (fingerprint.equals(shown)) {
            return;
        }
        shown = fingerprint;
        Texts.show(empty, 0);
        list.removeAllViews();
        List<Row> rows = new ArrayList<>();
        for (DayMatch match : view.matches) {
            rows.add(addRow(match, view));
        }
        save.setVisibility(view.locked ? View.GONE : View.VISIBLE);
        save.setEnabled(true);
        save.setOnClickListener(v -> save(day.league, view.matchDayId, rows));
    }

    private static final class Row {
        String matchId;
        EditText home;
        EditText away;
    }

    private Row addRow(DayMatch item, DayView day) {
        View view = getLayoutInflater().inflate(R.layout.item_match, list, false);
        list.addView(view);
        ((TextView) view.findViewById(R.id.header)).setText(getString(R.string.match_header,
                Texts.competition(requireContext(), item.match.competition),
                KICKOFF.format(Instant.ofEpochMilli(item.match.kickoffMillis))));
        ((TextView) view.findViewById(R.id.home_team)).setText(item.match.homeTeam);
        ((TextView) view.findViewById(R.id.away_team)).setText(item.match.awayTeam);

        Row row = new Row();
        row.matchId = item.match.matchId;
        row.home = view.findViewById(R.id.home_goals);
        row.away = view.findViewById(R.id.away_goals);
        // Many rows share the same view ids, so the typed text is kept in the view model instead.
        row.home.setSaveEnabled(false);
        row.away.setSaveEnabled(false);
        row.home.setContentDescription(getString(R.string.home_goals_of, item.match.homeTeam));
        row.away.setContentDescription(getString(R.string.home_goals_of, item.match.awayTeam));

        String[] draft = day.locked ? null : model.drafts.get(row.matchId);
        if (draft != null) {
            row.home.setText(draft[0]);
            row.away.setText(draft[1]);
        } else if (item.mine != null) {
            row.home.setText(String.valueOf(item.mine.homeGoals));
            row.away.setText(String.valueOf(item.mine.awayGoals));
        }
        row.home.setEnabled(!day.locked);
        row.away.setEnabled(!day.locked);
        if (!day.locked) {
            TextWatcher keep = new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    model.drafts.put(row.matchId, new String[] {
                            row.home.getText().toString(), row.away.getText().toString()});
                }
            };
            row.home.addTextChangedListener(keep);
            row.away.addTextChangedListener(keep);
        }

        if (item.result != null) {
            // Predictions are deleted once the day is scored, so only the result remains.
            view.findViewById(R.id.inputs).setVisibility(View.GONE);
            TextView result = view.findViewById(R.id.result);
            result.setText(item.result.voided
                    ? getString(R.string.postponed)
                    : getString(R.string.final_score, item.result.homeGoals, item.result.awayGoals));
            result.setVisibility(View.VISIBLE);
        }
        if (!item.others.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (PlayerPrediction other : item.others) {
                parts.add(getString(R.string.other_prediction,
                        other.username, other.homeGoals, other.awayGoals));
            }
            TextView others = view.findViewById(R.id.others);
            others.setText(getString(R.string.others, String.join(", ", parts)));
            others.setVisibility(View.VISIBLE);
        }
        return row;
    }

    private void save(LeagueInfo league, String matchDayId, List<Row> rows) {
        List<Prediction> predictions = new ArrayList<>();
        for (Row row : rows) {
            String home = row.home.getText().toString();
            String away = row.away.getText().toString();
            if (home.isEmpty() && away.isEmpty()) {
                continue;
            }
            if (home.isEmpty() || away.isEmpty()) {
                toast(R.string.fill_both);
                return;
            }
            try {
                predictions.add(new Prediction(row.matchId, Integer.parseInt(home), Integer.parseInt(away)));
            } catch (NumberFormatException e) {
                toast(R.string.error_prediction);
                return;
            }
        }
        if (predictions.isEmpty()) {
            toast(R.string.nothing_to_save);
            return;
        }
        save.setEnabled(false);
        SavePredictionsRequest request = new SavePredictionsRequest(matchDayId, predictions);
        model.repository().run(() -> model.repository().savePredictions(league, request), (view, error) -> {
            if (error == null) {
                for (Prediction p : predictions) {
                    model.drafts.remove(p.matchId);
                }
            }
            if (getView() == null) {
                return;
            }
            save.setEnabled(true);
            toast(error == null ? R.string.saved : Texts.error(error));
            if (model.selectedId() == league.id) {
                if (error == null) {
                    model.day.setValue(new MainViewModel.OfLeague<>(league, view));
                } else {
                    model.refresh();
                }
            }
        });
    }

    private void startCountdown(DayView view) {
        stopCountdown();
        banner.setVisibility(View.VISIBLE);
        if (view.scored) {
            banner.setText(R.string.results_in);
            return;
        }
        if (view.locked) {
            banner.setText(R.string.locked);
            return;
        }
        // Count down by the server's clock, whatever the phone's clock says.
        long end = SystemClock.elapsedRealtime() + view.lockAtMillis - view.serverTimeMillis;
        countdown = new CountDownTimer(Math.max(0, end - SystemClock.elapsedRealtime()), 500) {
            @Override
            public void onTick(long left) {
                banner.setText(getString(R.string.locks_in, DateUtils.formatElapsedTime((left + 999) / 1000)));
            }

            @Override
            public void onFinish() {
                banner.setText(R.string.locked);
                model.refresh();
            }
        }.start();
    }

    private void stopCountdown() {
        if (countdown != null) {
            countdown.cancel();
            countdown = null;
        }
    }

    private void clear() {
        stopCountdown();
        shown = null;
        list.removeAllViews();
        banner.setVisibility(View.GONE);
        save.setVisibility(View.GONE);
        Texts.show(empty, 0);
    }

    private void toast(int text) {
        Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show();
    }
}
