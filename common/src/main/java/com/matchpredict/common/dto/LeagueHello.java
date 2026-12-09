package com.matchpredict.common.dto;

/** League server -> Server 2: which league this is, and the token it was created with. */
public class LeagueHello {
    public int leagueId;
    public String token;

    public LeagueHello() {
    }

    public LeagueHello(int leagueId, String token) {
        this.leagueId = leagueId;
        this.token = token;
    }
}
