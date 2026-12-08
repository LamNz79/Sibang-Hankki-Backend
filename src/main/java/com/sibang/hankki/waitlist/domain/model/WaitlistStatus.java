package com.sibang.hankki.waitlist.domain.model;

public enum WaitlistStatus {
    WAITING, CALLED, SEATED, CANCELLED, NO_SHOW;

    public boolean active() {
        return this == WAITING || this == CALLED;
    }
}
