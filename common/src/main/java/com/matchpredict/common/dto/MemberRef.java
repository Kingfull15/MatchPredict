package com.matchpredict.common.dto;

/** One member of one league. */
public class MemberRef {
    public int leagueId;
    public int userId;

    public MemberRef() {
    }

    public MemberRef(int leagueId, int userId) {
        this.leagueId = leagueId;
        this.userId = userId;
    }
}
