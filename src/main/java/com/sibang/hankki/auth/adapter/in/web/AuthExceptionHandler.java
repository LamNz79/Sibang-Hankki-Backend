package com.sibang.hankki.auth.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sibang.hankki.user.application.exception.DuplicateEmailException;
import com.sibang.hankki.user.application.exception.DuplicateUseridException;
import com.sibang.hankki.user.application.exception.InvalidCustomerRegistrationException;
import com.sibang.hankki.user.application.exception.IncorrectCurrentPasswordException;
import com.sibang.hankki.user.application.exception.InvalidPasswordRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class AuthExceptionHandler {

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler({InvalidCustomerRegistrationException.class, InvalidPasswordRequestException.class})
    ErrorResponse badRequest(HttpServletRequest request) {
        return ErrorResponse.of(HttpStatus.BAD_REQUEST, request.getRequestURI());
    }

    @ResponseStatus(HttpStatus.FORBIDDEN)
    @ExceptionHandler(IncorrectCurrentPasswordException.class)
    ErrorResponse forbidden(HttpServletRequest request) {
        return ErrorResponse.of(HttpStatus.FORBIDDEN, request.getRequestURI());
    }

    @ResponseStatus(HttpStatus.CONFLICT)
    @ExceptionHandler(DuplicateUseridException.class)
    ErrorResponse conflict(HttpServletRequest request) {
        return ErrorResponse.of(HttpStatus.CONFLICT, request.getRequestURI());
    }

    /** Sign-up and profile changes both land here; the code tells it apart from a taken userid. */
    @ResponseStatus(HttpStatus.CONFLICT)
    @ExceptionHandler(DuplicateEmailException.class)
    ErrorResponse emailTaken(HttpServletRequest request) {
        return ErrorResponse.of(HttpStatus.CONFLICT, "EMAIL_TAKEN", request.getRequestURI());
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ErrorResponse(Instant timestamp, int status, String error, String code, String path) {

        static ErrorResponse of(HttpStatus status, String path) {
            return of(status, null, path);
        }

        static ErrorResponse of(HttpStatus status, String code, String path) {
            return new ErrorResponse(Instant.now(), status.value(), status.getReasonPhrase(), code, path);
        }
    }
}
