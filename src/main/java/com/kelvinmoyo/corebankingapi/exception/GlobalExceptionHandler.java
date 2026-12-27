package com.kelvinmoyo.corebankingapi.exception;

import com.kelvinmoyo.corebankingapi.entity.AuditAction;
import com.kelvinmoyo.corebankingapi.entity.AuditOutcome;
import com.kelvinmoyo.corebankingapi.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private final AuditService auditService;

    public GlobalExceptionHandler(AuditService auditService) {
        this.auditService = auditService;
    }

    @ExceptionHandler(EmailAlreadyExistsException.class)
    public ResponseEntity<Map<String, Object>> handleEmailAlreadyExists(EmailAlreadyExistsException ex) {
        return buildResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(CustomerNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleCustomerNotFound(CustomerNotFoundException ex) {
        return buildResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(AccountNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleAccountNotFound(AccountNotFoundException ex, HttpServletRequest request) {
        auditRejectedMoneyOperation(request, ex);
        return buildResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(InsufficientFundsException.class)
    public ResponseEntity<Map<String, Object>> handleInsufficientFunds(InsufficientFundsException ex, HttpServletRequest request) {
        auditRejectedMoneyOperation(request, ex);
        return buildResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidCredentials(InvalidCredentialsException ex) {
        return buildResponse(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    @ExceptionHandler(InvalidTransferException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidTransfer(InvalidTransferException ex, HttpServletRequest request) {
        auditRejectedMoneyOperation(request, ex);
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(OperationNotAllowedException.class)
    public ResponseEntity<Map<String, Object>> handleOperationNotAllowed(OperationNotAllowedException ex, HttpServletRequest request) {
        auditRejectedMoneyOperation(request, ex);
        return buildResponse(HttpStatus.valueOf(422), ex.getMessage());
    }

    // Runs AFTER the action's transaction has rolled back, so the failure row is written in
    // its own transaction and survives. Login failures are audited in AuthService instead.
    private void auditRejectedMoneyOperation(HttpServletRequest request, Exception ex) {
        if (!"POST".equals(request.getMethod())) return;
        String path = request.getRequestURI();
        AuditAction action = path.endsWith("/deposit") ? AuditAction.DEPOSIT
                : path.endsWith("/withdraw") ? AuditAction.WITHDRAWAL
                : path.endsWith("/transfer") ? AuditAction.TRANSFER
                : null;
        if (action == null) return;
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String actor = auth == null ? null : auth.getName();
        auditService.recordIndependently(actor, action, AuditOutcome.FAILURE, "ACCOUNT", null, ex.getClass().getSimpleName());
    }

    private ResponseEntity<Map<String, Object>> buildResponse(HttpStatus status, String message) {
        Map<String, Object> body = Map.of(
                "timestamp", Instant.now().toString(),
                "status", status.value(),
                "error", status.getReasonPhrase(),
                "message", message
        );
        return ResponseEntity.status(status).body(body);
    }
}
