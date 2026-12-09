package com.matchpredict.app.ui;

import android.content.Intent;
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

import com.google.android.material.tabs.TabLayout;
import com.matchpredict.app.R;
import com.matchpredict.common.dto.AchievementEntry;
import com.matchpredict.common.dto.AchievementHolder;
import com.matchpredict.common.dto.LeaderboardEntry;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class LeaderboardFragment extends Fragment {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy");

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

        View details = view.findViewById(R.id.details);
        details.setOnClickListener(v -> startActivity(new Intent(requireContext(), LeagueDetailsActivity.class)
                .putExtra(LeagueDetailsActivity.LEAGUE_ID, model.selectedId())));
        model.leagues.observe(getViewLifecycleOwner(), leagues -> {
            details.setVisibility(leagues.isEmpty() ? View.INVISIBLE : View.VISIBLE);
            if (leagues.isEmpty()) {
                Texts.show(empty, R.string.no_leagues);
            }
        });

        View standings = view.findViewById(R.id.standings);
        View achievementsPage = view.findViewById(R.id.achievements_page);
        TabLayout tabs = view.findViewById(R.id.sub_tabs);
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                boolean first = tab.getPosition() == 0;
                standings.setVisibility(first ? View.VISIBLE : View.GONE);
                achievementsPage.setVisibility(first ? View.GONE : View.VISIBLE);
                model.achievementsShown = !first;
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
        if (model.achievementsShown) {
            tabs.selectTab(tabs.getTabAt(1));
        }
        ViewGroup achievements = view.findViewById(R.id.achievements);
        model.achievements.observe(getViewLifecycleOwner(), list -> {
            achievements.removeAllViews();
            if (list != null) {
                for (AchievementEntry entry : list.value.achievements) {
                    addAchievement(achievements, entry);
                }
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

    private void addAchievement(ViewGroup parent, AchievementEntry entry) {
        View row = getLayoutInflater().inflate(R.layout.item_achievement, parent, false);
        ((TextView) row.findViewById(R.id.title)).setText(AchievementTexts.title(entry.code));
        ((TextView) row.findViewById(R.id.condition)).setText(AchievementTexts.description(entry.code));
        StringBuilder holders = new StringBuilder();
        for (AchievementHolder holder : entry.holders) {
            if (holders.length() > 0) {
                holders.append('\n');
            }
            holders.append(getString(R.string.achievement_holder, holder.username,
                    LocalDate.parse(holder.date).format(DATE)));
        }
        TextView list = row.findViewById(R.id.holders);
        list.setText(entry.holders.isEmpty() ? getString(R.string.achievement_nobody) : holders.toString());
        list.setTextColor(ContextCompat.getColor(requireContext(),
                entry.holders.isEmpty() ? R.color.text_secondary : R.color.primary));
        parent.addView(row);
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
