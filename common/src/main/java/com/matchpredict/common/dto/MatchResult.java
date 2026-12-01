package com.matchpredict.common.dto;

/** The 90-minute score, or voided for a postponed, cancelled or unfinished match. */
public class MatchResult {
    public String matchId;
    public boolean voided;
    public int homeGoals;
    public int awayGoals;

    public static MatchResult finished(String matchId, int homeGoals, int awayGoals) {
        MatchResult result = new MatchResult();
        result.matchId = matchId;
        result.homeGoals = homeGoals;
        result.awayGoals = awayGoals;
        return result;
    }

    public static MatchResult voided(String matchId) {
        MatchResult result = new MatchResult();
        result.matchId = matchId;
        result.voided = true;
        return result;
    }
}
