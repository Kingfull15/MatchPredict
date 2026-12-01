package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class MatchesPacket {
    public int leagueId;
    public String matchDayId;
    /** Calendar date in Europe/Skopje, yyyy-MM-dd. */
    public String date;
    public List<Match> matches = new ArrayList<>();
}
