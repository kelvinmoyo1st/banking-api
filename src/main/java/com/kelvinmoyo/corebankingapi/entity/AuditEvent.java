package com.kelvinmoyo.corebankingapi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

// Append-only: no setters, every column non-updatable. Never put secrets in detail.
@Entity
@Table(name = "audit_events")
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(updatable = false)
    private String actor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private AuditAction action;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private AuditOutcome outcome;

    @Column(length = 50, updatable = false)
    private String targetType;

    @Column(updatable = false)
    private Long targetId;

    @Column(length = 500, updatable = false)
    private String detail;

    protected AuditEvent() {
    }

    public AuditEvent(String actor, AuditAction action, AuditOutcome outcome,
                      String targetType, Long targetId, String detail) {
        this.occurredAt = Instant.now();
        this.actor = truncate(actor, 255);
        this.action = action;
        this.outcome = outcome;
        this.targetType = truncate(targetType, 50);
        this.targetId = targetId;
        this.detail = truncate(detail, 500);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    public Long getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public String getActor() { return actor; }
    public AuditAction getAction() { return action; }
    public AuditOutcome getOutcome() { return outcome; }
    public String getTargetType() { return targetType; }
    public Long getTargetId() { return targetId; }
    public String getDetail() { return detail; }
}
