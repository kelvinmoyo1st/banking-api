package com.kelvinmoyo.corebankingapi.service;

import com.kelvinmoyo.corebankingapi.dto.CustomerMapper;
import com.kelvinmoyo.corebankingapi.dto.CustomerRegistrationRequest;
import com.kelvinmoyo.corebankingapi.dto.CustomerResponse;
import com.kelvinmoyo.corebankingapi.entity.AuditAction;
import com.kelvinmoyo.corebankingapi.entity.AuditOutcome;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.exception.CustomerNotFoundException;
import com.kelvinmoyo.corebankingapi.exception.EmailAlreadyExistsException;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final CustomerMapper customerMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public CustomerService(CustomerRepository customerRepository, CustomerMapper customerMapper,
                           PasswordEncoder passwordEncoder, AuditService auditService) {
        this.customerRepository = customerRepository;
        this.customerMapper = customerMapper;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    // Transactional so the SUCCESS audit row commits or rolls back with the customer insert.
    @Transactional
    public CustomerResponse registerCustomer(CustomerRegistrationRequest request) {
        if (customerRepository.existsByEmail(request.getEmail())) {
            throw duplicate(request.getEmail());
        }

        String hashedPassword = passwordEncoder.encode(request.getPassword());
        Customer customer = new Customer(request.getFirstName(), request.getLastName(), request.getEmail(), hashedPassword);

        try {
            Customer saved = customerRepository.save(customer);
            auditService.recordSuccess(saved.getEmail(), AuditAction.REGISTRATION, "CUSTOMER", saved.getId(), null);
            return customerMapper.toResponse(saved);
        } catch (DataIntegrityViolationException e) {
            throw duplicate(request.getEmail());
        }
    }

    // The enclosing transaction will roll back, so the failure row goes in its own transaction.
    private EmailAlreadyExistsException duplicate(String email) {
        auditService.recordIndependently(email, AuditAction.REGISTRATION, AuditOutcome.FAILURE,
                "CUSTOMER", null, "email already exists");
        return new EmailAlreadyExistsException(email);
    }

    public CustomerResponse getProfile(String email) {
        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new CustomerNotFoundException(email));
        return customerMapper.toResponse(customer);
    }
}
