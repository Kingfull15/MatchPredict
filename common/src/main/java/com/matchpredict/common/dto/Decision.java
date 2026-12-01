package com.matchpredict.common.dto;

public class Decision {
    public long id;
    public boolean accept;

    public Decision() {
    }

    public Decision(long id, boolean accept) {
        this.id = id;
        this.accept = accept;
    }
}
