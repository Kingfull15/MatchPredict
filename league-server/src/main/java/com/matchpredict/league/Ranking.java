package com.matchpredict.league;

import com.matchpredict.common.dto.LeaderboardEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Orders players by points, then exact scores. Players equal on both share a rank
 * (1, 2, 2, 4) and are listed alphabetically.
 */
final class Ranking {
    private static final Comparator<LeaderboardEntry> ORDER = Comparator
            .<LeaderboardEntry>comparingInt(e -> e.points).reversed()
            .thenComparing(Comparator.<LeaderboardEntry>comparingInt(e -> e.exactScores).reversed())
            .thenComparing(e -> e.username, String.CASE_INSENSITIVE_ORDER);

    private Ranking() {
    }

    static List<LeaderboardEntry> rank(List<LeaderboardEntry> players) {
        List<LeaderboardEntry> sorted = new ArrayList<>(players);
        sorted.sort(ORDER);
        for (int i = 0; i < sorted.size(); i++) {
            LeaderboardEntry entry = sorted.get(i);
            LeaderboardEntry above = i == 0 ? null : sorted.get(i - 1);
            boolean tied = above != null && above.points == entry.points && above.exactScores == entry.exactScores;
            entry.rank = tied ? above.rank : i + 1;
        }
        return sorted;
    }
}
