package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

/** One match as a particular player sees it. */
public class DayMatch {
    public Match match;
    /** This player. Null if there is no prediction. */
    public Prediction mine;
    public List<PlayerPrediction> others = new ArrayList<>();
    /** Filled in once the day is scored. */
    public MatchResult result;
}
