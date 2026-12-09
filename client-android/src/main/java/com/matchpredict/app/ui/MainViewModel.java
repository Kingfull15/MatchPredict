package com.matchpredict.app.ui;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.matchpredict.app.MatchPredictApp;
import com.matchpredict.app.data.Repository;
import com.matchpredict.common.dto.AchievementList;
import com.matchpredict.common.dto.DayView;
import com.matchpredict.common.dto.Leaderboard;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.PendingList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the tabs show: my leagues, the selected league's leaderboard and match day, and the
 * pending requests. Reloads on every change and retries while a server is unreachable.
 */
public class MainViewModel extends AndroidViewModel {
    private static final long RETRY_MS = 5000;

    /** A value together with the league it belongs to. */
    static final class OfLeague<T> {
        final LeagueInfo league;
        final T value;

        OfLeague(LeagueInfo league, T value) {
            this.league = league;
            this.value = value;
        }
    }

    final MutableLiveData<List<LeagueInfo>> leagues = new MutableLiveData<>();
    final MutableLiveData<OfLeague<Leaderboard>> leaderboard = new MutableLiveData<>();
    final MutableLiveData<OfLeague<AchievementList>> achievements = new MutableLiveData<>();
    final MutableLiveData<OfLeague<DayView>> day = new MutableLiveData<>();
    final MutableLiveData<PendingList> requests = new MutableLiveData<>();
    /** A text to show above the screen while something cannot be loaded, or 0. */
    private final MutableLiveData<Integer> problem = new MutableLiveData<>(0);

    /** Score fields typed but not saved yet, by match id: home and away. */
    final Map<String, String[]> drafts = new HashMap<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable retry = this::refresh;
    private int selectedId = -1;
    private final MutableLiveData<Integer> selection = new MutableLiveData<>(-1);
    /** Which sub-tab of the leaderboard is open. */
    boolean achievementsShown;
    private boolean visible;
    /** Replies from an older round of loading are ignored. */
    private int generation;

    public MainViewModel(@NonNull Application application) {
        super(application);
    }

    Repository repository() {
        return ((MatchPredictApp) getApplication()).repository();
    }

    /** Changes when another league is picked in a dropdown. */
    LiveData<Integer> selection() {
        return selection;
    }

    LiveData<Integer> problem() {
        return problem;
    }

    int selectedId() {
        return selectedId;
    }

    void select(int leagueId) {
        if (leagueId != selectedId) {
            selectedId = leagueId;
            selection.setValue(leagueId);
            refresh();
        }
    }

    void setVisible(boolean value) {
        visible = value;
        if (value) {
            refresh();
        } else {
            handler.removeCallbacks(retry);
        }
    }

    void refresh() {
        if (!visible || !repository().isLoggedIn()) {
            return;
        }
        handler.removeCallbacks(retry);
        int round = ++generation;
        problem.setValue(0);
        load(round, repository()::pendingRequests, requests::setValue);
        load(round, repository()::myLeagues, list -> {
            leagues.setValue(list.leagues);
            repository().keepConnected(list.leagues);
            LeagueInfo selected = pick(list.leagues);
            if (selected == null) {
                selectedId = -1;
                leaderboard.setValue(null);
                achievements.setValue(null);
                day.setValue(null);
                return;
            }
            selectedId = selected.id;
            load(round, () -> repository().leaderboard(selected),
                    board -> ifSelected(selected, () -> leaderboard.setValue(new OfLeague<>(selected, board))));
            load(round, () -> repository().achievements(selected), list2 -> ifSelected(selected,
                    () -> achievements.setValue(new OfLeague<>(selected, list2))));
            load(round, () -> repository().day(selected),
                    view -> ifSelected(selected, () -> day.setValue(new OfLeague<>(selected, view))));
        });
    }

    private interface Receiver<T> {
        void accept(T value);
    }

    private <T> void load(int round, Repository.Task<T> task, Receiver<T> receiver) {
        repository().run(task, (value, error) -> {
            if (round != generation) {
                return;
            }
            if (error == null) {
                receiver.accept(value);
            } else {
                problem.setValue(Texts.error(error));
                handler.removeCallbacks(retry);
                if (visible) {
                    handler.postDelayed(retry, RETRY_MS);
                }
            }
        });
    }

    private void ifSelected(LeagueInfo league, Runnable action) {
        if (league.id == selectedId) {
            action.run();
        }
    }

    private LeagueInfo pick(List<LeagueInfo> list) {
        for (LeagueInfo league : list) {
            if (league.id == selectedId) {
                return league;
            }
        }
        return list.isEmpty() ? null : list.get(0);
    }

    static List<String> names(List<LeagueInfo> list) {
        List<String> names = new ArrayList<>();
        for (LeagueInfo league : list) {
            names.add(league.name);
        }
        return names;
    }

    @Override
    protected void onCleared() {
        handler.removeCallbacks(retry);
    }
}
