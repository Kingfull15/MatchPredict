package com.matchpredict.app.ui;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.matchpredict.app.MatchPredictApp;
import com.matchpredict.app.data.Repository;

/** One form submission; survives screen rotation. */
public class SubmitViewModel extends AndroidViewModel {
    static final class State {
        final boolean busy;
        final boolean done;
        final int error;

        State(boolean busy, boolean done, int error) {
            this.busy = busy;
            this.done = done;
            this.error = error;
        }
    }

    private final MutableLiveData<State> state = new MutableLiveData<>(new State(false, false, 0));

    public SubmitViewModel(@NonNull Application application) {
        super(application);
    }

    LiveData<State> state() {
        return state;
    }

    <T> void submit(Repository.Task<T> task) {
        if (state.getValue().busy) {
            return;
        }
        state.setValue(new State(true, false, 0));
        ((MatchPredictApp) getApplication()).repository().run(task, (value, error) ->
                state.setValue(error == null
                        ? new State(false, true, 0)
                        : new State(false, false, Texts.error(error))));
    }
}
