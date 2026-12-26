package com.kelvinmoyo.corebankingapi.repository;

import com.kelvinmoyo.corebankingapi.entity.AuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {
}
