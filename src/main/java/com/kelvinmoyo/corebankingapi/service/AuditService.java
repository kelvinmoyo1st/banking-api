package com.kelvinmoyo.corebankingapi.service;

import com.kelvinmoyo.corebankingapi.entity.AuditAction;
import com.kelvinmoyo.corebankingapi.entity.AuditEvent;
import com.kelvinmoyo.corebankingapi.entity.AuditOutcome;
import com.kelvinmoyo.corebankingapi.repository.AuditEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

    private final AuditEventRepository repository;

    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    // Success rows: must join the transaction of the action they describe, so a rolled-back
    // action leaves no "success" row behind.
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSuccess(String actor, AuditAction action, String targetType, Long targetId, String detail) {
        repository.save(new AuditEvent(actor, action, AuditOutcome.SUCCESS, targetType, targetId, detail));
    }

    // Failure rows (and login events, which have no surrounding transaction): own transaction,
    // so they commit even if an enclosing transaction rolls back.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependently(String actor, AuditAction action, AuditOutcome outcome,
                                    String targetType, Long targetId, String detail) {
        repository.save(new AuditEvent(actor, action, outcome, targetType, targetId, detail));
    }
}
