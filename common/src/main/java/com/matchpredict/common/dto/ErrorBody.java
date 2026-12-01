package com.matchpredict.common.dto;

public class ErrorBody {
    public String code;
    public String message;

    public ErrorBody() {
    }

    public ErrorBody(String code, String message) {
        this.code = code;
        this.message = message;
    }
}
