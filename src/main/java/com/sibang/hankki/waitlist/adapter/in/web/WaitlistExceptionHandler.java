package com.sibang.hankki.waitlist.adapter.in.web;

import com.sibang.hankki.waitlist.application.exception.WaitlistException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class WaitlistExceptionHandler {

    @ExceptionHandler(WaitlistException.class)
    ResponseEntity<WaitlistErrorResponse> waitlist(WaitlistException exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(exception.code().status());
        return ResponseEntity.status(status).body(new WaitlistErrorResponse(
                Instant.now(), status.value(), status.getReasonPhrase(), exception.code().name(),
                exception.getMessage(), request.getRequestURI()));
    }

    record WaitlistErrorResponse(
            Instant timestamp, int status, String error, String code, String message, String path) {
    }
}
