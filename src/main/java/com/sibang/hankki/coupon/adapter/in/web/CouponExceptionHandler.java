package com.sibang.hankki.coupon.adapter.in.web;

import com.sibang.hankki.coupon.application.exception.CouponException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class CouponExceptionHandler {

    @ExceptionHandler(CouponException.class)
    ResponseEntity<CouponErrorResponse> coupon(CouponException exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(exception.code().status());
        return ResponseEntity.status(status).body(new CouponErrorResponse(
                Instant.now(), status.value(), status.getReasonPhrase(), exception.code().name(),
                exception.getMessage(), request.getRequestURI()));
    }

    record CouponErrorResponse(
            Instant timestamp, int status, String error, String code, String message, String path) {
    }
}
