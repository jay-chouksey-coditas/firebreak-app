package com.firebreak.app.web;

import com.firebreak.common.ApiError;
import com.firebreak.common.ConflictException;
import com.firebreak.common.FirebreakException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.ValidationException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps every error to an {@link ApiError} body. Bodies never contain class names, stack frames or
 * cause text: {@link FirebreakException} messages are written to be shown; everything else gets a
 * fixed message per status.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);
    static final String TRACE_ID_KEY = TraceIdFilter.MDC_KEY;

    @ExceptionHandler(NotFoundException.class)
    ResponseEntity<Object> notFound(NotFoundException e) {
        return respond(HttpStatus.NOT_FOUND, e.code(), e.getMessage(), "Resource not found", List.of());
    }

    @ExceptionHandler(ForbiddenException.class)
    ResponseEntity<Object> forbidden(ForbiddenException e) {
        return respond(HttpStatus.FORBIDDEN, e.code(), e.getMessage(), "Access denied", List.of());
    }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<Object> conflict(ConflictException e) {
        return respond(HttpStatus.CONFLICT, e.code(), e.getMessage(), "Request conflicts with current state", List.of());
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Object> validation(ValidationException e) {
        return respond(HttpStatus.BAD_REQUEST, e.code(), e.getMessage(), "Request is invalid", e.details());
    }

    @ExceptionHandler(UnauthorizedException.class)
    ResponseEntity<Object> unauthorized(UnauthorizedException e) {
        return respond(HttpStatus.UNAUTHORIZED, e.code(), e.getMessage(), "Authentication required", List.of());
    }

    @ExceptionHandler(FirebreakException.class)
    ResponseEntity<Object> otherFirebreak(FirebreakException e) {
        LOG.error("Unmapped FirebreakException subtype {}", e.getClass().getName(), e);
        return internal();
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception e) {
        LOG.error("Unhandled exception", e);
        return internal();
    }

    /** Framework errors (bad JSON, unknown route, wrong method, ...) keep their status but use the {@link ApiError} body. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        String code = switch (statusCode.value()) {
            case 400 -> "BAD_REQUEST";
            case 404 -> "NOT_FOUND";
            case 405 -> "METHOD_NOT_ALLOWED";
            case 406 -> "NOT_ACCEPTABLE";
            case 415 -> "UNSUPPORTED_MEDIA_TYPE";
            default -> statusCode.is5xxServerError() ? "INTERNAL_ERROR" : "REQUEST_ERROR";
        };
        String message = status != null ? status.getReasonPhrase() : "Request error";
        ResponseEntity<Object> response = respond(statusCode, code, null, message, List.of());
        HttpHeaders merged = new HttpHeaders();
        if (headers != null) {
            merged.putAll(headers);
        }
        merged.putAll(response.getHeaders());
        return new ResponseEntity<>(response.getBody(), merged, statusCode);
    }

    /** Bean-validation failures: 400 with the names of the invalid fields (never the rejected values). */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<String> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + (f.getDefaultMessage() == null ? "is invalid" : f.getDefaultMessage()))
                .distinct().toList();
        return respond(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request is invalid", "Request is invalid", fields);
    }

    private ResponseEntity<Object> internal() {
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", null, "Internal error", List.of());
    }

    private ResponseEntity<Object> respond(
            HttpStatusCode status, String code, String message, String fallback, List<String> details) {
        String text = ApiErrorSanitizer.sanitize(message == null || message.isBlank() ? fallback : message);
        List<String> safeDetails = details == null ? List.of() : details.stream().map(ApiErrorSanitizer::sanitize).toList();
        ApiError body = new ApiError(code, text, safeDetails, MDC.get(TRACE_ID_KEY));
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
