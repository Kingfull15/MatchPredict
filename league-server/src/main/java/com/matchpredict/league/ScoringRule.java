package com.matchpredict.league;

/**
 * Points for one match, based on the 90-minute score: 3 for the exact score, 1 for the right
 * outcome (home win, draw or away win), otherwise 0.
 */
public final class ScoringRule {
    public static final int EXACT = 3;
    public static final int OUTCOME = 1;

    private ScoringRule() {
    }

    public static int points(int predictedHome, int predictedAway, int home, int away) {
        if (predictedHome == home && predictedAway == away) {
            return EXACT;
        }
        boolean sameOutcome = Integer.signum(predictedHome - predictedAway) == Integer.signum(home - away);
        return sameOutcome ? OUTCOME : 0;
    }
}
