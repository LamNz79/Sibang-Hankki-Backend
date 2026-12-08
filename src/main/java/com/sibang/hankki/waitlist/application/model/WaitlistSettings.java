package com.sibang.hankki.waitlist.application.model;

public record WaitlistSettings(boolean enabled, String queuePrefix, int maxCalls) {

    public static final WaitlistSettings DEFAULTS = new WaitlistSettings(false, "A", 3);
}
