package com.sibang.hankki.community.adapter.in.web;

import com.sibang.hankki.community.application.exception.CommunityException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class CommunityExceptionHandler {

    @ExceptionHandler(CommunityException.class)
    ResponseEntity<CommunityErrorResponse> community(CommunityException exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(exception.code().status());
        return ResponseEntity.status(status).body(new CommunityErrorResponse(
                Instant.now(), status.value(), status.getReasonPhrase(), exception.code().name(),
                exception.getMessage(), request.getRequestURI()));
    }

    record CommunityErrorResponse(
            Instant timestamp, int status, String error, String code, String message, String path) {
    }
}
