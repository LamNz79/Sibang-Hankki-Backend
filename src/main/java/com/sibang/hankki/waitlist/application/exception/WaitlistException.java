package com.sibang.hankki.waitlist.application.exception;

public class WaitlistException extends RuntimeException {

    public enum Code {
        WAITLIST_DISABLED(409),
        WAITLIST_ALREADY_QUEUED(409),
        WAITLIST_MAX_CALLS_REACHED(409),
        WAITLIST_INVALID_TRANSITION(409),
        WAITLIST_IDEMPOTENCY_CONFLICT(409),
        WAITLIST_MEMBER_TOKEN_INVALID(400),
        WAITLIST_INVALID_REQUEST(400),
        WAITLIST_FORBIDDEN(403),
        WAITLIST_NOT_FOUND(404);

        private final int status;

        Code(int status) {
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private final Code code;

    public WaitlistException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
