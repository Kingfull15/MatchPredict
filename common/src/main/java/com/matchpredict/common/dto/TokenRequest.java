package com.matchpredict.common.dto;

/** A session token, used to authenticate a connection. */
public class TokenRequest {
    public String token;

    public TokenRequest() {
    }

    public TokenRequest(String token) {
        this.token = token;
    }
}
