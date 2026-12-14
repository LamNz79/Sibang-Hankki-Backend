package com.sibang.hankki.reward.application.exception;

public class RewardException extends RuntimeException {

    public enum Code {
        REWARD_INVALID_REQUEST(400),
        REWARD_NOT_FOUND(404),
        REWARD_BIRTH_DATE_LOCKED(409);

        private final int status;

        Code(int status) {
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private final Code code;

    public RewardException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
