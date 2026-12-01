package com.matchpredict.league;

import com.matchpredict.common.dto.LeaderboardEntry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankingTest {
    @Test
    void ordersByPointsThenExactScoresAndSharesEqualRanks() {
        List<LeaderboardEntry> ranked = Ranking.rank(List.of(
                player("dave", 1, 0), player("carl", 4, 0), player("Bob", 4, 1),
                player("alice", 4, 0), player("erin", 6, 1)));

        assertEquals(List.of("1 erin", "2 Bob", "3 alice", "3 carl", "5 dave"),
                ranked.stream().map(e -> e.rank + " " + e.username).toList());
    }

    private static LeaderboardEntry player(String name, int points, int exact) {
        LeaderboardEntry entry = new LeaderboardEntry();
        entry.username = name;
        entry.points = points;
        entry.exactScores = exact;
        return entry;
    }
}
