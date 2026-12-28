package com.sibang.hankki.user.application.exception;

public class DuplicateEmailException extends RuntimeException {

    public DuplicateEmailException() {
        super("email already has an account");
    }
}
