package com.matchpredict.common.dto;

/** Server 2 -> Server 1: proves it is the real Server 2. */
public class ServerHello {
    public String secret;

    public ServerHello() {
    }

    public ServerHello(String secret) {
        this.secret = secret;
    }
}
