package com.sibang.hankki.community.application.exception;

public class CommunityException extends RuntimeException {

    public enum Code {
        COMMUNITY_INVALID_REQUEST(400),
        COMMUNITY_POST_NOT_FOUND(404),
        COMMUNITY_RESTAURANT_NOT_FOUND(404),
        COMMUNITY_POST_STATE(409),
        COMMUNITY_COUPON_NOT_AVAILABLE(409);

        private final int status;

        Code(int status) {
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private final Code code;

    public CommunityException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
