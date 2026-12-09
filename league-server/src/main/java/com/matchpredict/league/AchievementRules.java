package com.matchpredict.league;

import com.matchpredict.common.dto.LeaderboardEntry;
import com.matchpredict.common.protocol.Achievement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Settles one matchday: new totals and the achievements earned. Voided matches are left out
 * before this is called. A match that was not predicted ends a points streak, and a matchday
 * without any prediction ends the run of matchdays.
 */
final class AchievementRules {
    /** A member's running totals. */
    static final class Player {
        final int userId;
        final String username;
        int points;
        int exactScores;
        /** Matches in a row with at least one point. */
        int streak;
        /** Matchdays in a row with a prediction. */
        int dayStreak;
        int predicted;

        Player(int userId, String username) {
            this.userId = userId;
            this.username = username;
        }
    }

    private static final int MIN_PERFECT_MATCHES = 3;
    private static final int HAT_TRICK_EXACT = 3;
    private static final int MIN_WINNER_PLAYERS = 2;
    private static final int CLIMB_PLACES = 3;
    private static final int TOP_AFTER_DAYS = 3;

    private AchievementRules() {
    }

    /**
     * Updates the players in place.
     *
     * @param days      what each player scored per match in kickoff order, null for no prediction
     * @param matchDays settled matchdays including this one
     * @return the achievements whose condition holds, by user id; some may be earned already
     */
    static Map<Integer, Set<String>> settle(List<Player> players, Map<Integer, List<Integer>> days, int matchDays) {
        Map<Integer, Integer> before = ranks(players);
        Map<Integer, Set<String>> earned = new LinkedHashMap<>();
        Map<Integer, Integer> dayPoints = new HashMap<>();
        for (Player player : players) {
            Set<String> mine = new LinkedHashSet<>();
            earned.put(player.userId, mine);
            List<Integer> scores = days.get(player.userId);
            int total = 0;
            int exact = 0;
            int made = 0;
            boolean perfect = scores.size() >= MIN_PERFECT_MATCHES;
            for (Integer score : scores) {
                if (score != null) {
                    made++;
                    total += score;
                    exact += score == ScoringRule.EXACT ? 1 : 0;
                }
                boolean scored = score != null && score > 0;
                perfect &= scored;
                player.streak = scored ? player.streak + 1 : 0;
                if (player.streak >= 5) {
                    mine.add(Achievement.ON_FIRE);
                }
                if (player.streak >= 10) {
                    mine.add(Achievement.UNSTOPPABLE);
                }
            }
            player.points += total;
            player.exactScores += exact;
            player.predicted += made;
            player.dayStreak = made > 0 ? player.dayStreak + 1 : 0;
            if (made > 0) {
                dayPoints.put(player.userId, total);
            }
            addIf(mine, player.exactScores >= 1, Achievement.BULLSEYE);
            addIf(mine, player.exactScores >= 5, Achievement.SHARPSHOOTER);
            addIf(mine, player.exactScores >= 25, Achievement.ORACLE);
            addIf(mine, exact >= HAT_TRICK_EXACT, Achievement.HAT_TRICK);
            addIf(mine, perfect, Achievement.PERFECT_DAY);
            addIf(mine, player.dayStreak >= 7, Achievement.REGULAR);
            addIf(mine, player.predicted >= 50, Achievement.VETERAN);
            addIf(mine, player.points >= 100, Achievement.CENTURY);
        }
        int best = dayPoints.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        Map<Integer, Integer> after = ranks(players);
        for (Player player : players) {
            Set<String> mine = earned.get(player.userId);
            addIf(mine, dayPoints.size() >= MIN_WINNER_PLAYERS && best > 0
                    && dayPoints.getOrDefault(player.userId, -1) == best, Achievement.DAY_WINNER);
            addIf(mine, before.get(player.userId) - after.get(player.userId) >= CLIMB_PLACES, Achievement.CLIMBER);
            // Without points everybody would be a shared number one.
            addIf(mine, matchDays >= TOP_AFTER_DAYS && after.get(player.userId) == 1 && player.points > 0,
                    Achievement.TOP_OF_THE_TABLE);
        }
        return earned;
    }

    private static void addIf(Set<String> set, boolean condition, String code) {
        if (condition) {
            set.add(code);
        }
    }

    private static Map<Integer, Integer> ranks(List<Player> players) {
        List<LeaderboardEntry> entries = new ArrayList<>();
        for (Player player : players) {
            LeaderboardEntry entry = new LeaderboardEntry();
            entry.userId = player.userId;
            entry.username = player.username;
            entry.points = player.points;
            entry.exactScores = player.exactScores;
            entries.add(entry);
        }
        Map<Integer, Integer> ranks = new HashMap<>();
        Ranking.rank(entries).forEach(entry -> ranks.put(entry.userId, entry.rank));
        return ranks;
    }
}
