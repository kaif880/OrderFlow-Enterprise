package com.orderflow.auth.repository;

import com.orderflow.auth.domain.SecurityAuditEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SecurityAuditEventRepository extends JpaRepository<SecurityAuditEvent, UUID> {

    List<SecurityAuditEvent> findByOrderByOccurredAtDesc(Pageable pageable);

    List<SecurityAuditEvent> findByEventTypeOrderByOccurredAtDesc(String eventType, Pageable pageable);
}
