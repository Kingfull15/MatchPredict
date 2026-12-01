package com.matchpredict.app.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.matchpredict.app.R;
import com.matchpredict.common.dto.LeaderboardEntry;

import java.util.ArrayList;
import java.util.List;

public class LeaderboardFragment extends Fragment {
    public LeaderboardFragment() {
        super(R.layout.fragment_leaderboard);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        MainViewModel model = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        LeaguePicker.bind(view.findViewById(R.id.league_spinner), getViewLifecycleOwner(), model);

        RankingAdapter adapter = new RankingAdapter(model.repository().username());
        ((RecyclerView) view.findViewById(R.id.ranking)).setAdapter(adapter);
        TextView empty = view.findViewById(R.id.empty);

        model.leagues.observe(getViewLifecycleOwner(), leagues -> {
            if (leagues.isEmpty()) {
                Texts.show(empty, R.string.no_leagues);
            }
        });
        model.leaderboard.observe(getViewLifecycleOwner(), board -> {
            List<LeaderboardEntry> entries =
                    board == null ? new ArrayList<>() : board.value.entries;
            adapter.show(entries);
            if (board != null) {
                Texts.show(empty, entries.isEmpty() ? R.string.no_players : 0);
            }
        });
    }

    private static final class RankingAdapter extends RecyclerView.Adapter<RankingAdapter.Row> {
        static final class Row extends RecyclerView.ViewHolder {
            Row(View view) {
                super(view);
            }
        }

        private final String ownName;
        private List<LeaderboardEntry> entries = new ArrayList<>();

        RankingAdapter(String ownName) {
            this.ownName = ownName;
        }

        void show(List<LeaderboardEntry> values) {
            entries = values;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Row(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_rank, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Row row, int position) {
            LeaderboardEntry entry = entries.get(position);
            View view = row.itemView;
            ((TextView) view.findViewById(R.id.rank)).setText(String.valueOf(entry.rank));
            ((TextView) view.findViewById(R.id.name)).setText(entry.username);
            ((TextView) view.findViewById(R.id.exact)).setText(
                    view.getContext().getString(R.string.exact_scores, entry.exactScores));
            ((TextView) view.findViewById(R.id.points)).setText(String.valueOf(entry.points));
            view.setBackgroundColor(entry.username.equals(ownName)
                    ? ContextCompat.getColor(view.getContext(), R.color.highlight)
                    : 0);
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }
    }
}
