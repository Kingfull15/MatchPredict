package com.matchpredict.common.protocol;

/** Machine-readable error codes. The client turns them into texts from strings.xml. */
public final class ErrorCode {
    public static final String BAD_REQUEST = "BAD_REQUEST";
    public static final String INTERNAL = "INTERNAL";
    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String INVALID_USERNAME = "INVALID_USERNAME";
    public static final String INVALID_EMAIL = "INVALID_EMAIL";
    public static final String INVALID_PASSWORD = "INVALID_PASSWORD";
    public static final String USERNAME_TAKEN = "USERNAME_TAKEN";
    public static final String EMAIL_TAKEN = "EMAIL_TAKEN";
    public static final String WRONG_CREDENTIALS = "WRONG_CREDENTIALS";
    public static final String INVALID_LEAGUE_NAME = "INVALID_LEAGUE_NAME";
    public static final String NO_COMPETITION = "NO_COMPETITION";
    public static final String CREATION_FAILED = "CREATION_FAILED";
    public static final String UNKNOWN_CODE = "UNKNOWN_CODE";
    public static final String ALREADY_MEMBER = "ALREADY_MEMBER";
    public static final String ALREADY_REQUESTED = "ALREADY_REQUESTED";
    public static final String NOT_ADMIN = "NOT_ADMIN";
    public static final String NOT_MEMBER = "NOT_MEMBER";
    public static final String LOCKED = "LOCKED";
    public static final String INVALID_PREDICTION = "INVALID_PREDICTION";
    public static final String UPSTREAM_UNAVAILABLE = "UPSTREAM_UNAVAILABLE";

    public static final String INVALID_MESSAGE = "INVALID_MESSAGE";
    public static final String ADMIN_CANNOT_LEAVE = "ADMIN_CANNOT_LEAVE";

    private ErrorCode() {
    }
}
