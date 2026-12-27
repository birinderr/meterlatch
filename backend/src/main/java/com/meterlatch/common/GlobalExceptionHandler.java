package com.meterlatch.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApi(ApiException ex, HttpServletRequest request) {
        return error(ex.status(), ex.code(), ex.getMessage(), request, ex.retryAfterSeconds(), ex.resetAt());
    }

    /** Names the first invalid field, so a form can explain what to fix. Never echoes the value. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleInvalidBody(MethodArgumentNotValidException ex, HttpServletRequest request) {
        FieldError field = ex.getBindingResult().getFieldError();
        String message = field == null
                ? "Request is invalid"
                : field.getField() + " " + field.getDefaultMessage();
        return error(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_REQUEST, message, request, null, null);
    }

    @ExceptionHandler({
            ConstraintViolationException.class,
            MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<ApiError> handleInvalid(Exception ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_REQUEST, "Request is invalid", request, null, null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(NoResourceFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND, "Resource was not found", request, null, null);
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiError> handleDataAccess(DataAccessException ex, HttpServletRequest request) {
        log.error("Database error requestId={}", requestId(request), ex);
        return error(
                HttpStatus.SERVICE_UNAVAILABLE,
                ErrorCodes.DEPENDENCY_UNAVAILABLE,
                request.getRequestURI().startsWith("/api/v2/")
                        ? "The service is temporarily unavailable; try again"
                        : "Admission result is uncertain; retry with the same idempotency key",
                request,
                null,
                null
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unexpected error requestId={}", requestId(request), ex);
        return error(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "Unexpected server error",
                request,
                null,
                null
        );
    }

    private static ResponseEntity<ApiError> error(
            HttpStatus status,
            String code,
            String message,
            HttpServletRequest request,
            Integer retryAfterSeconds,
            String resetAt
    ) {
        HttpHeaders headers = new HttpHeaders();
        if (retryAfterSeconds != null) {
            headers.add(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        }
        return new ResponseEntity<>(
                new ApiError(code, message, requestId(request), retryAfterSeconds, resetAt),
                headers,
                status
        );
    }

    private static String requestId(HttpServletRequest request) {
        Object value = request.getAttribute(RequestIdFilter.ATTR);
        return value == null ? "unknown" : value.toString();
    }
}
