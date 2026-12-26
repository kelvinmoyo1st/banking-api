package com.kelvinmoyo.corebankingapi.service;

import com.kelvinmoyo.corebankingapi.dto.LoginRequest;
import com.kelvinmoyo.corebankingapi.dto.LoginResponse;
import com.kelvinmoyo.corebankingapi.entity.AuditAction;
import com.kelvinmoyo.corebankingapi.entity.AuditOutcome;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.exception.InvalidCredentialsException;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;

    public AuthService(CustomerRepository customerRepository, PasswordEncoder passwordEncoder,
                       JwtService jwtService, AuditService auditService) {
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
    }

    public LoginResponse login(LoginRequest request) {
        Customer customer = customerRepository.findByEmail(request.email()).orElse(null);

        if (customer == null || !passwordEncoder.matches(request.password(), customer.getPasswordHash())) {
            // Same message for unknown email and wrong password (no account enumeration).
            // The audit row records the attempted email, never the password.
            auditService.recordIndependently(request.email(), AuditAction.LOGIN, AuditOutcome.FAILURE,
                    "CUSTOMER", null, "invalid credentials");
            throw new InvalidCredentialsException("Invalid email or password");
        }

        auditService.recordIndependently(customer.getEmail(), AuditAction.LOGIN, AuditOutcome.SUCCESS,
                "CUSTOMER", customer.getId(), null);
        String token = jwtService.generateToken(customer.getEmail(), customer.getRole().name());
        return new LoginResponse(token);
    }
}
