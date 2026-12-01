package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

/** Server 2 -> Server 1: a league and the competitions it follows. */
public class LeagueRegistration {
    public int leagueId;
    public String name;
    public List<String> competitions = new ArrayList<>();

    public LeagueRegistration() {
    }

    public LeagueRegistration(int leagueId, String name, List<String> competitions) {
        this.leagueId = leagueId;
        this.name = name;
        this.competitions = competitions;
    }
}
