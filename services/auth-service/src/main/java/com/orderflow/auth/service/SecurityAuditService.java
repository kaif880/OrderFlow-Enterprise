package com.orderflow.auth.service;

import com.orderflow.auth.domain.SecurityAuditEvent;
import com.orderflow.auth.repository.SecurityAuditEventRepository;
import com.orderflow.common.contract.CorrelationConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Records security-relevant authentication, session, and RBAC events in PostgreSQL
 * using an isolated transaction so failed-attempt audits are never rolled back.
 */
@Service
public class SecurityAuditService {

    private static final Logger log = LoggerFactory.getLogger(SecurityAuditService.class);

    private final SecurityAuditEventRepository repository;

    public SecurityAuditService(SecurityAuditEventRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(
            String eventType,
            UUID actorUserId,
            String actorEmail,
            UUID targetUserId,
            String targetEmail,
            String outcome,
            String reason,
            String clientIp,
            String userAgent
    ) {
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        String sanitizedReason = sanitize(reason, 512);
        String sanitizedAgent = sanitize(userAgent, 512);

        SecurityAuditEvent event = new SecurityAuditEvent(
                eventType,
                actorUserId,
                actorEmail,
                targetUserId,
                targetEmail,
                outcome,
                sanitizedReason,
                correlationId,
                sanitize(clientIp, 64),
                sanitizedAgent
        );
        repository.save(event);
        log.info("Security audit event recorded [type={}, outcome={}, actor={}, target={}]",
                eventType, outcome, actorEmail, targetEmail);
    }

    @Transactional(readOnly = true)
    public List<SecurityAuditEvent> findRecent(int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.findByOrderByOccurredAtDesc(PageRequest.of(0, safeLimit));
    }

    private String sanitize(String input, int maxLen) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }
}
