package com.balansync.api;

import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;

@RestControllerAdvice
class ApiErrors {
    static class Failure extends RuntimeException {
        final int status;
        Failure(int status, String message) { super(message); this.status = status; }
    }
    static Failure bad(String message) { return new Failure(400, message); }
    static Failure unauthorized() { return new Failure(401, "Your session has expired. Please sign in again."); }
    static Failure missing() { return new Failure(404, "The requested record was not found."); }
    @ExceptionHandler(Failure.class)
    ResponseEntity<?> failure(Failure e) { return ResponseEntity.status(e.status).body(Map.of("message", e.getMessage())); }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<?> validation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getTarget() instanceof Models.ResetRequest
                ? "Please enter a valid email address." : "Check the supplied values and try again.";
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }
    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    ResponseEntity<?> invalid(Exception e) { return ResponseEntity.badRequest().body(Map.of("message", "Check the supplied values and try again.")); }
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> duplicate() { return ResponseEntity.status(409).body(Map.of("message", "That username, email, account number or account name is already in use.")); }
    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<?> database(RuntimeException e) {
        // Opening a transactional connection can fail before JdbcTemplate runs.
        // Log codes and exception types only: messages can contain credentials.
        java.sql.SQLException sql = null;
        var causes = new java.util.StringJoiner(" -> ");
        int depth = 0;
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            causes.add(cause.getClass().getSimpleName());
            if (cause instanceof java.sql.SQLException failure) sql = failure;
            if (++depth >= 16) break;
        }
        org.slf4j.LoggerFactory.getLogger(getClass()).error(
            "Database operation failed ({}; SQLState={}; vendorCode={}; causes={}).",
            e.getClass().getSimpleName(), sql == null ? "unknown" : sql.getSQLState(),
            sql == null ? 0 : sql.getErrorCode(), causes);
        return ResponseEntity.status(503).body(Map.of("message", "The database is temporarily unavailable. Please try again."));
    }
}
