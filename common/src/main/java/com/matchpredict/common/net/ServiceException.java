package com.matchpredict.common.net;

/** An expected failure that is reported to the other side as an ERROR reply. */
public class ServiceException extends Exception {
    private final String code;

    public ServiceException(String code, String message) {
        super(message);
        this.code = code;
    }

    public ServiceException(String code) {
        this(code, code);
    }

    public String code() {
        return code;
    }
}
