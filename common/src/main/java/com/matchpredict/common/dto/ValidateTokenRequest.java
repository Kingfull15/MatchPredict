package com.matchpredict.common.dto;

public class ValidateTokenRequest {
    public int leagueId;
    public String token;

    public ValidateTokenRequest() {
    }

    public ValidateTokenRequest(int leagueId, String token) {
        this.leagueId = leagueId;
        this.token = token;
    }
}
