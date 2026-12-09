package com.matchpredict.league;

import com.matchpredict.common.protocol.Achievement;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AchievementRulesTest {
    private final List<AchievementRules.Player> players = new ArrayList<>();
    private int days;

    @Test
    void countsStreaksAcrossDaysAndAMissedMatchBreaksThem() {
        AchievementRules.Player ana = player(1);
        assertFalse(day(scores(1, 1, 3)).get(1).contains(Achievement.ON_FIRE));
        assertTrue(day(scores(1, 1)).get(1).contains(Achievement.ON_FIRE));
        day(scores(1, null, 1));
        assertEquals(1, ana.streak);
    }

    @Test
    void perfectDayNeedsThreeMatchesAllWithPoints() {
        player(1);
        assertFalse(day(scores(3, 3)).get(1).contains(Achievement.PERFECT_DAY));
        assertFalse(day(scores(1, 1, 0)).get(1).contains(Achievement.PERFECT_DAY));
        assertFalse(day(scores(1, 1, null)).get(1).contains(Achievement.PERFECT_DAY));
        assertTrue(day(scores(1, 1, 1)).get(1).contains(Achievement.PERFECT_DAY));
    }

    @Test
    void exactScoresAndTotals() {
        AchievementRules.Player ana = player(1);
        Set<String> first = day(scores(3, 3, 3)).get(1);
        assertTrue(first.containsAll(List.of(Achievement.BULLSEYE, Achievement.HAT_TRICK)));
        assertFalse(first.contains(Achievement.SHARPSHOOTER));
        assertTrue(day(scores(3, 3)).get(1).contains(Achievement.SHARPSHOOTER));
        ana.points = 99;
        ana.exactScores = 24;
        ana.predicted = 49;
        assertTrue(day(scores(3)).get(1).containsAll(
                List.of(Achievement.ORACLE, Achievement.CENTURY, Achievement.VETERAN)));
    }

    @Test
    void sevenMatchdaysInARow() {
        player(1);
        for (int i = 0; i < 6; i++) {
            assertFalse(day(scores(0)).get(1).contains(Achievement.REGULAR));
        }
        day(scores((Integer) null));
        for (int i = 0; i < 6; i++) {
            assertFalse(day(scores(0)).get(1).contains(Achievement.REGULAR));
        }
        assertTrue(day(scores(0)).get(1).contains(Achievement.REGULAR));
    }

    @Test
    void tiedWinnersBothCountButNotAtZeroPoints() {
        player(1);
        player(2);
        Map<Integer, Set<String>> zero = day(scores(0), scores(0));
        assertFalse(zero.get(1).contains(Achievement.DAY_WINNER));
        Map<Integer, Set<String>> tie = day(scores(1), scores(1));
        assertTrue(tie.get(1).contains(Achievement.DAY_WINNER));
        assertTrue(tie.get(2).contains(Achievement.DAY_WINNER));
        assertFalse(tie.get(1).contains(Achievement.TOP_OF_THE_TABLE), "only two matchdays");
        assertTrue(day(scores(1), scores(0)).get(1).contains(Achievement.TOP_OF_THE_TABLE));
    }

    @Test
    void climbingThreePlaces() {
        player(1).points = 30;
        player(2).points = 20;
        player(3).points = 10;
        AchievementRules.Player last = player(4);
        assertFalse(day(scores(0), scores(0), scores(0), scores(3, 3, 3, 3, 3, 3, 3))
                .get(4).contains(Achievement.CLIMBER), "two places, from fourth to second");
        last.points = 0;
        assertTrue(day(scores(0), scores(0), scores(0), scores(3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3))
                .get(4).contains(Achievement.CLIMBER), "three places, from fourth to first");
    }

    private AchievementRules.Player player(int id) {
        AchievementRules.Player player = new AchievementRules.Player(id, "p" + id);
        players.add(player);
        return player;
    }

    private static List<Integer> scores(Integer... values) {
        return Arrays.asList(values);
    }

    @SafeVarargs
    private Map<Integer, Set<String>> day(List<Integer>... scores) {
        Map<Integer, List<Integer>> byUser = new HashMap<>();
        for (int i = 0; i < scores.length; i++) {
            byUser.put(players.get(i).userId, scores[i]);
        }
        return AchievementRules.settle(players, byUser, ++days);
    }
}
