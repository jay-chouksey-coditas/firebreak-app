package com.firebreak.people.internal.web;

import com.firebreak.common.ApiError;
import com.firebreak.common.ValidationException;
import com.firebreak.people.internal.paging.AckTokenService;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The errors that differ from the app's general mapping, for the people controllers only: validation is 422, an expired ack link 410. */
@RestControllerAdvice(basePackages = "com.firebreak.people.internal.web")
@Order(Ordered.HIGHEST_PRECEDENCE)
class PeopleExceptionAdvice {

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<ApiError> validation(ValidationException e) {
        return json(HttpStatus.UNPROCESSABLE_ENTITY, new ApiError(e.code(), e.getMessage(), e.details(), MDC.get("traceId")));
    }

    @ExceptionHandler(AckTokenService.Expired.class)
    ResponseEntity<ApiError> expired(AckTokenService.Expired e) {
        return json(HttpStatus.GONE, new ApiError("GONE", e.getMessage(), List.of(), MDC.get("traceId")));
    }

    private static ResponseEntity<ApiError> json(HttpStatus status, ApiError body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
