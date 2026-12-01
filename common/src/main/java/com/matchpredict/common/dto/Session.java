package com.matchpredict.common.dto;

public class Session {
    public String token;
    public int userId;
    public String username;

    public Session() {
    }

    public Session(String token, int userId, String username) {
        this.token = token;
        this.userId = userId;
        this.username = username;
    }
}
