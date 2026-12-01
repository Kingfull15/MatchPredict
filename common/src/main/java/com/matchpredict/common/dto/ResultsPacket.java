package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class ResultsPacket {
    public int leagueId;
    public String matchDayId;
    public List<MatchResult> results = new ArrayList<>();
}
