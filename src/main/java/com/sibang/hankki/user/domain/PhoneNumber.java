package com.sibang.hankki.user.domain;

import java.util.regex.Pattern;

public final class PhoneNumber {

    /** Full Vietnamese number, or an international one with + or 00. Mirrors isValidPhone in the web app. */
    private static final Pattern PHONE = Pattern.compile(
            "(0|(\\+|00)?840?)[1-9]\\d{8,9}|(\\+|00)(?!84)[1-9]\\d{7,14}");

    private PhoneNumber() {
    }

    public static boolean isValid(String value) {
        return PHONE.matcher(value.replaceAll("[\\s().-]", "")).matches();
    }
}
