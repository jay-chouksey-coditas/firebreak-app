package com.firebreak.admin.internal.web;

import com.firebreak.admin.internal.auth.RateLimitedException;
import com.firebreak.admin.internal.plan.BillingUnavailableException;
import com.firebreak.common.ApiError;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps the one error only admin raises, a rate limit, to 429. It runs before the app's general handler (which would
 * answer 500 for an exception type it does not know); every other error is left to the app.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class AdminExceptionAdvice {

    @ExceptionHandler(RateLimitedException.class)
    ResponseEntity<ApiError> rateLimited(RateLimitedException e) {
        ApiError body = new ApiError(e.code(), e.getMessage(), List.of(), MDC.get("traceId"));
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "60")
                .contentType(MediaType.APPLICATION_JSON).body(body);
    }

    @ExceptionHandler(BillingUnavailableException.class)
    ResponseEntity<ApiError> billingUnavailable(BillingUnavailableException e) {
        ApiError body = new ApiError(e.code(), e.getMessage(), List.of(), MDC.get("traceId"));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
