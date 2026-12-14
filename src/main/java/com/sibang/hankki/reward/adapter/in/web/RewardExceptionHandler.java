package com.sibang.hankki.reward.adapter.in.web;

import com.sibang.hankki.reward.application.exception.RewardException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class RewardExceptionHandler {

    @ExceptionHandler(RewardException.class)
    ResponseEntity<RewardErrorResponse> reward(RewardException exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(exception.code().status());
        return ResponseEntity.status(status).body(new RewardErrorResponse(
                Instant.now(), status.value(), status.getReasonPhrase(), exception.code().name(),
                exception.getMessage(), request.getRequestURI()));
    }

    record RewardErrorResponse(
            Instant timestamp, int status, String error, String code, String message, String path) {
    }
}
