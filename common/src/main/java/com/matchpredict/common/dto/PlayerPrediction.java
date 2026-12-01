package com.matchpredict.common.dto;

/** The prediction of another player, only sent after the lock. */
public class PlayerPrediction {
    public String username;
    public int homeGoals;
    public int awayGoals;
}
