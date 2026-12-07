package com.firebreak.catalog.internal.web;

import com.firebreak.catalog.api.ImportFailedException;
import com.firebreak.catalog.internal.imports.ImportParseException;
import com.firebreak.common.ApiError;
import com.firebreak.common.ValidationException;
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
 * The catalog errors that differ from the app's general mapping, for the catalog controllers only: validation is 422
 * (not 400), an unreadable import is 413 / 415 / 422, a failed import is 422 with the full result, a missing
 * {@code If-Match} is 428. Everything else is left to the app.
 */
@RestControllerAdvice(basePackages = "com.firebreak.catalog.internal.web")
@Order(Ordered.HIGHEST_PRECEDENCE)
class CatalogExceptionAdvice {

    @ExceptionHandler(ImportFailedException.class)
    ResponseEntity<Object> importFailed(ImportFailedException e) {
        return json(HttpStatus.UNPROCESSABLE_ENTITY, new FailedImportBody(e.code(), e.getMessage(), e.details(),
                MDC.get("traceId"), ServiceRequests.ImportDto.of(e.result())));
    }

    @ExceptionHandler(ImportParseException.class)
    ResponseEntity<Object> unreadable(ImportParseException e) {
        HttpStatus status = switch (e.kind()) {
            case TOO_LARGE -> HttpStatus.CONTENT_TOO_LARGE;
            case UNSUPPORTED_MEDIA_TYPE -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case INVALID -> HttpStatus.UNPROCESSABLE_ENTITY;
        };
        return json(status, error(e));
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Object> validation(ValidationException e) {
        return json(HttpStatus.UNPROCESSABLE_ENTITY, error(e));
    }

    @ExceptionHandler(PreconditionRequiredException.class)
    ResponseEntity<Object> preconditionRequired(PreconditionRequiredException e) {
        return json(HttpStatus.PRECONDITION_REQUIRED, new ApiError(e.code(), e.getMessage(), List.of(), MDC.get("traceId")));
    }

    private static ApiError error(ValidationException e) {
        return new ApiError(e.code(), e.getMessage(), e.details(), MDC.get("traceId"));
    }

    private static ResponseEntity<Object> json(HttpStatus status, Object body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /** The error body of a failed import: the usual fields plus the whole result. */
    record FailedImportBody(String code, String message, List<String> details, String traceId,
            ServiceRequests.ImportDto result) {
    }
}
