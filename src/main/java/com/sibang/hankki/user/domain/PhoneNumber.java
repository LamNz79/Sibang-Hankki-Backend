package com.sibang.hankki.user.domain;

import java.util.regex.Pattern;

public final class PhoneNumber {

    /**
     * Full Vietnamese or Korean (+82) number, or another international one with + or 00.
     * Mirrors isValidPhone in the web app.
     */
    private static final Pattern PHONE = Pattern.compile(
            "(0|(\\+|00)?840?)[1-9]\\d{8,9}"
                    + "|(\\+|00)820?([17]0\\d{8}|2\\d{7,8}|[3-6]\\d{8,9})"
                    + "|(\\+|00)(?!8[24])[1-9]\\d{7,14}");

    private PhoneNumber() {
    }

    public static boolean isValid(String value) {
        return PHONE.matcher(value.replaceAll("[\\s().-]", "")).matches();
    }
}
