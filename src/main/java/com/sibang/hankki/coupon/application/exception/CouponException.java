package com.sibang.hankki.coupon.application.exception;

public class CouponException extends RuntimeException {

    public enum Code {
        COUPON_INVALID_REQUEST(400),
        COUPON_NOT_FOUND(404),
        COUPON_RESERVATION_NOT_FOUND(404),
        COUPON_SOLD_OUT(409),
        COUPON_ALREADY_CLAIMED(409),
        COUPON_EXPIRED(409),
        COUPON_NOT_AVAILABLE(409),
        COUPON_ALREADY_USED(409),
        COUPON_NOT_APPLICABLE(409),
        COUPON_RESERVATION_STATE(409),
        COUPON_MIN_SPEND(409),
        COUPON_BUDGET_EXCEEDED(409);

        private final int status;

        Code(int status) {
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private final Code code;

    public CouponException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
