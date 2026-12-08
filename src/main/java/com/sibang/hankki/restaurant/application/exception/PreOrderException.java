package com.sibang.hankki.restaurant.application.exception;

public class PreOrderException extends RuntimeException {

    public enum Code {
        PRE_ORDER_DISABLED(Kind.CONFLICT),
        PRE_ORDER_TOO_MANY_ITEMS(Kind.INVALID),
        PRE_ORDER_DUPLICATE_MENU_ITEM(Kind.INVALID),
        PRE_ORDER_INVALID_QUANTITY(Kind.INVALID),
        PRE_ORDER_MENU_ITEM_NOT_FOUND(Kind.INVALID),
        PRE_ORDER_MENU_ITEM_UNAVAILABLE(Kind.CONFLICT),
        PRE_ORDER_CURRENCY_MISMATCH(Kind.CONFLICT),
        PRE_ORDER_BELOW_MIN_SUBTOTAL(Kind.INVALID),
        PRE_ORDER_NOT_FOUND(Kind.NOT_FOUND),
        PRE_ORDER_INVALID_STATE(Kind.CONFLICT),
        PRE_ORDER_INVALID_DECLINE_REASON(Kind.INVALID),
        PRE_ORDER_NO_AVAILABLE_MENU(Kind.CONFLICT),
        SERVICE_SETTINGS_INVALID(Kind.INVALID),
        WAITLIST_ACTIVATION_GATE(Kind.CONFLICT);

        private final Kind kind;

        Code(Kind kind) {
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }

    public enum Kind { INVALID, CONFLICT, NOT_FOUND }

    private final Code code;

    public PreOrderException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
