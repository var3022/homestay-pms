package com.homestay.pms_backend.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homestay.pms_backend.security.StaffAuthenticationException;
import com.homestay.pms_backend.security.refreshtoken.AuthCookieManager;
import com.homestay.pms_backend.security.refreshtoken.InvalidRefreshTokenException;
import com.homestay.pms_backend.security.refreshtoken.RefreshTokenCollisionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final AuthCookieManager authCookieManager;

    public GlobalExceptionHandler(@Autowired(required = false) AuthCookieManager authCookieManager) {
        this.authCookieManager = authCookieManager;
    }

    public GlobalExceptionHandler() {
        this(null);
    }

    @ExceptionHandler(InvalidRefreshTokenException.class)
    public ResponseEntity<ErrorResponse> handleInvalidRefreshToken(
            InvalidRefreshTokenException exception) {

        log.warn("Invalid refresh token operation rejected: {}", exception.getMessage());

        ResponseCookie clearCookie = authCookieManager != null
                ? authCookieManager.createRemovalCookie()
                : ResponseCookie.from("__Host-pms-refresh", "")
                        .httpOnly(true).secure(true).path("/").sameSite("Strict").maxAge(0).build();

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.UNAUTHORIZED.value(),
                "Unauthorized",
                "Invalid or expired session"
        );

        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(RefreshTokenCollisionException.class)
    public ResponseEntity<ErrorResponse> handleRefreshTokenCollision(
            RefreshTokenCollisionException exception) {

        log.info("Concurrent refresh token rotation collision: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.CONFLICT.value(),
                "Conflict",
                "A concurrent refresh attempt rotated this session within the grace window.",
                "REFRESH_CONCURRENCY_COLLISION"
        );

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(OriginValidationException.class)
    public ResponseEntity<ErrorResponse> handleOriginValidation(
            OriginValidationException exception) {

        log.warn("Origin validation failed: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.FORBIDDEN.value(),
                "Forbidden",
                "Cross-origin request rejected"
        );

        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(
            AccessDeniedException exception) {

        log.warn("Access denied: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.FORBIDDEN.value(),
                "Forbidden",
                "Access is denied."
        );

        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(StaffAuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleStaffAuthentication(
            StaffAuthenticationException exception) {

        log.warn("Authentication failure rejected: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.UNAUTHORIZED.value(),
                "Unauthorized",
                StaffAuthenticationException.DEFAULT_MESSAGE
        );

        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception) {

        log.warn("Malformed HTTP request body: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.BAD_REQUEST.value(),
                "Bad Request",
                "Malformed or unreadable request body"
        );

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ErrorResponse> handleDataAccessException(
            DataAccessException exception) {

        java.sql.SQLException sqlException = findSqlException(exception);
        if (sqlException != null) {
            String sqlState = sqlException.getSQLState();
            String msg = sqlException.getMessage() != null ? sqlException.getMessage() : "";

            // PostgreSQL exclusion constraint violation (SQLSTATE 23P01)
            if ("23P01".equals(sqlState) && msg.contains("ex_room_assignments_no_overlap")) {
                log.warn("Room assignment exclusion constraint conflict (SQLSTATE 23P01): {}", msg);
                return ResponseEntity
                        .status(HttpStatus.CONFLICT)
                        .header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .header(HttpHeaders.PRAGMA, "no-cache")
                        .body(new ErrorResponse(
                                Instant.now(),
                                HttpStatus.CONFLICT.value(),
                                "Conflict",
                                "Room is already assigned for the requested dates."
                        ));
            }

            // PostgreSQL serialization failure (SQLSTATE 40001)
            if ("40001".equals(sqlState)) {
                log.warn("Database serialization failure (SQLSTATE 40001): {}", msg);
                return ResponseEntity
                        .status(HttpStatus.CONFLICT)
                        .header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .header(HttpHeaders.PRAGMA, "no-cache")
                        .body(new ErrorResponse(
                                Instant.now(),
                                HttpStatus.CONFLICT.value(),
                                "Conflict",
                                "Concurrent modification conflict. Please refresh and try again."
                        ));
            }

            // PostgreSQL lock timeout (SQLSTATE 55P03)
            if ("55P03".equals(sqlState)) {
                log.warn("Database lock timeout (SQLSTATE 55P03): {}", msg);
                return ResponseEntity
                        .status(HttpStatus.CONFLICT)
                        .header(HttpHeaders.RETRY_AFTER, "1")
                        .header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .header(HttpHeaders.PRAGMA, "no-cache")
                        .body(new ErrorResponse(
                                Instant.now(),
                                HttpStatus.CONFLICT.value(),
                                "Conflict",
                                "Database lock acquisition timed out. Please retry."
                        ));
            }

            // PostgreSQL deadlock detected (SQLSTATE 40P01) — never classify as normal business conflict
            if ("40P01".equals(sqlState)) {
                log.error("Database deadlock detected (SQLSTATE 40P01)", exception);
                return ResponseEntity
                        .status(HttpStatus.SERVICE_UNAVAILABLE)
                        .header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .header(HttpHeaders.PRAGMA, "no-cache")
                        .body(new ErrorResponse(
                                Instant.now(),
                                HttpStatus.SERVICE_UNAVAILABLE.value(),
                                "Service Unavailable",
                                "A temporary database lock contention occurred. Please refresh state before retrying."
                        ));
            }
        }

        log.error("Internal database access exception encountered during request processing", exception);

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                "Internal Server Error",
                "An internal database error occurred. Please try again later."
        );

        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    private static java.sql.SQLException findSqlException(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof java.sql.SQLException sqlEx) {
                return sqlEx;
            }
            current = current.getCause();
        }
        return null;
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFound(
            ResourceNotFoundException exception) {

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.NOT_FOUND.value(),
                "Resource Not Found",
                exception.getMessage()
        );

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ErrorResponse> handleDuplicateResource(
            DuplicateResourceException exception) {

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.CONFLICT.value(),
                "Duplicate Resource",
                exception.getMessage()
        );

        return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
    }

    @ExceptionHandler(StatementDuplicateWarningException.class)
    public ResponseEntity<Map<String, Object>> handleStatementDuplicateWarning(
            StatementDuplicateWarningException exception) {

        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "timestamp", Instant.now().toString(),
                "status", HttpStatus.CONFLICT.value(),
                "error", "Conflict",
                "message", exception.getMessage(),
                "duplicateWarnings", exception.getDuplicateWarnings()
        ));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ValidationErrorResponse> handleValidationException(
            MethodArgumentNotValidException exception) {

        Map<String, String> errors = exception.getBindingResult()
                .getFieldErrors()
                .stream()
                .collect(Collectors.toMap(
                        error -> error.getField(),
                        error -> error.getDefaultMessage(),
                        (existing, replacement) -> existing
                ));

        ValidationErrorResponse response = new ValidationErrorResponse(
                Instant.now(),
                HttpStatus.BAD_REQUEST.value(),
                "Validation Failed",
                "One or more fields are invalid",
                errors
        );

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(BusinessValidationException.class)
    public ResponseEntity<ErrorResponse> handleBusinessValidation(
            BusinessValidationException exception) {

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.BAD_REQUEST.value(),
                "Business Validation Failed",
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(response);
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ErrorResponse> handleIdempotencyConflict(
            IdempotencyConflictException exception) {

        log.warn("Idempotency payload conflict rejected: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.UNPROCESSABLE_ENTITY.value(),
                "Unprocessable Entity",
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.UNPROCESSABLE_ENTITY)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(IdempotencyExpiredException.class)
    public ResponseEntity<ErrorResponse> handleIdempotencyExpired(
            IdempotencyExpiredException exception) {

        log.warn("Idempotency key expired: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.CONFLICT.value(),
                "Conflict",
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @ExceptionHandler(IdempotencyInProgressException.class)
    public ResponseEntity<ErrorResponse> handleIdempotencyInProgress(
            IdempotencyInProgressException exception) {

        log.warn("Idempotency request in progress: {}", exception.getMessage());

        ErrorResponse response = new ErrorResponse(
                Instant.now(),
                HttpStatus.CONFLICT.value(),
                "Conflict",
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    public record ErrorResponse(
            Instant timestamp,
            int status,
            String error,
            String message,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            String code
    ) {
        public ErrorResponse(Instant timestamp, int status, String error, String message) {
            this(timestamp, status, error, message, null);
        }
    }

    public record ValidationErrorResponse(
            Instant timestamp,
            int status,
            String error,
            String message,
            Map<String, String> fields
    ) {
    }
}
