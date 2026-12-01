package com.matchpredict.common.dto;

public class Prediction {
    public String matchId;
    public int homeGoals;
    public int awayGoals;

    public Prediction() {
    }

    public Prediction(String matchId, int homeGoals, int awayGoals) {
        this.matchId = matchId;
        this.homeGoals = homeGoals;
        this.awayGoals = awayGoals;
    }
}
