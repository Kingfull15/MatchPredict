package com.matchpredict.common.dto;

public class Member {
    public int userId;
    public String username;

    public Member() {
    }

    public Member(int userId, String username) {
        this.userId = userId;
        this.username = username;
    }
}
