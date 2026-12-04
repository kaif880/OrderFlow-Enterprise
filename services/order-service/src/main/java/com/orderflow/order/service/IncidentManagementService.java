package com.orderflow.order.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.contract.ResilienceDtos.InternalIncidentReportRequest;
import com.orderflow.common.messaging.InboxEventEntity;
import com.orderflow.common.messaging.InboxEventRepository;
import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.common.messaging.OutboxEventEntity;
import com.orderflow.common.messaging.OutboxEventRepository;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.order.domain.Incident;
import com.orderflow.order.domain.IncidentAction;
import com.orderflow.order.domain.IncidentActionType;
import com.orderflow.order.domain.IncidentFailureCategory;
import com.orderflow.order.domain.IncidentRecoveryActionType;
import com.orderflow.order.domain.IncidentSeverity;
import com.orderflow.order.domain.IncidentStatus;
import com.orderflow.order.domain.SagaCompensationStatus;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.dto.IncidentDtos.IncidentActionItem;
import com.orderflow.order.dto.IncidentDtos.IncidentDetailResponse;
import com.orderflow.order.dto.IncidentDtos.IncidentItem;
import com.orderflow.order.dto.IncidentDtos.IncidentRecoverRequest;
import com.orderflow.order.dto.IncidentDtos.IncidentRecoverResponse;
import com.orderflow.order.dto.IncidentDtos.IncidentSummaryResponse;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.repository.IncidentActionRepository;
import com.orderflow.order.repository.IncidentRepository;
import com.orderflow.order.repository.SagaCompensationRepository;
import com.orderflow.order.repository.SagaInstanceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Persistent operational incident registry with deterministic active-incident deduplication,
 * REQUIRES_NEW crash-safe recording, RBAC-enforced operator workflow, and audited guarded recovery actions.
 */
@Service
public class IncidentManagementService {

    private static final Logger log = LoggerFactory.getLogger(IncidentManagementService.class);
    private static final List<IncidentStatus> ACTIVE_STATUSES = List.of(IncidentStatus.OPEN, IncidentStatus.ACKNOWLEDGED);

    private final IncidentRepository incidentRepository;
    private final IncidentActionRepository actionRepository;
    private final SagaInstanceRepository sagaRepository;
    private final SagaCompensationRepository compensationRepository;
    private final OutboxEventRepository outboxRepository;
    private final InboxEventRepository inboxRepository;
    private final EventMonitorService eventMonitorService;
    private final ObjectProvider<OrderSagaCoordinator> sagaCoordinatorProvider;
    private final TransactionTemplate requiresNewTx;

    public IncidentManagementService(
            IncidentRepository incidentRepository,
            IncidentActionRepository actionRepository,
            SagaInstanceRepository sagaRepository,
            SagaCompensationRepository compensationRepository,
            OutboxEventRepository outboxRepository,
            InboxEventRepository inboxRepository,
            EventMonitorService eventMonitorService,
            ObjectProvider<OrderSagaCoordinator> sagaCoordinatorProvider,
            PlatformTransactionManager transactionManager
    ) {
        this.incidentRepository = incidentRepository;
        this.actionRepository = actionRepository;
        this.sagaRepository = sagaRepository;
        this.compensationRepository = compensationRepository;
        this.outboxRepository = outboxRepository;
        this.inboxRepository = inboxRepository;
        this.eventMonitorService = eventMonitorService;
        this.sagaCoordinatorProvider = sagaCoordinatorProvider;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Always persists in REQUIRES_NEW so caller rollbacks (e.g. failed Saga/broker calls)
     * never discard the incident record. Deduplicates concurrently by dedupKey while OPEN/ACKNOWLEDGED.
     */
    public IncidentItem reportOrDeduplicate(
            IncidentFailureCategory category,
            IncidentSeverity severity,
            String affectedService,
            String dedupKey,
            String title,
            String summary,
            String correlationId,
            UUID sagaId,
            UUID orderId,
            UUID outboxEventId,
            UUID inboxEventId,
            UUID compensationId,
            int retryCount,
            String error
    ) {
        String effectiveKey = (dedupKey != null && !dedupKey.isBlank())
                ? dedupKey.trim()
                : category.name() + ":" + affectedService + ":" + (sagaId != null ? sagaId : "global");

        for (int attempt = 0; attempt < 10; attempt++) {
            try {
                Incident saved = requiresNewTx.execute(status -> upsertInTx(
                        category, severity, affectedService, effectiveKey, title, summary,
                        correlationId, sagaId, orderId, outboxEventId, inboxEventId,
                        compensationId, retryCount, error
                ));
                return toItem(saved);
            } catch (DataIntegrityViolationException | OptimisticLockingFailureException race) {
                log.debug("Concurrent incident deduplication retry [attempt={}, dedupKey={}]", attempt + 1, effectiveKey);
            }
        }
        Incident fallback = requiresNewTx.execute(status -> incidentRepository
                .findFirstByDedupKeyAndStatusIn(effectiveKey, ACTIVE_STATUSES)
                .orElseThrow());
        return toItem(fallback);
    }

    @Transactional
    public IncidentItem recordExternalReport(InternalIncidentReportRequest req) {
        IncidentFailureCategory category = parseCategory(req.failureCategory());
        IncidentSeverity severity = parseSeverity(req.severity());
        UUID outboxId = (category == IncidentFailureCategory.OUTBOX_EXHAUSTED || category == IncidentFailureCategory.BROKER_OUTAGE)
                ? req.recordId() : null;
        UUID inboxId = category == IncidentFailureCategory.DLQ_POISON_EVENT ? req.recordId() : null;
        UUID compId = category == IncidentFailureCategory.COMPENSATION_EXHAUSTED ? req.recordId() : null;

        String title = (req.title() != null && !req.title().isBlank())
                ? req.title()
                : category.name() + " on " + req.affectedService();
        String service = req.affectedService() != null ? req.affectedService() : "orderflow";
        String dedupKey = req.dedupKey() != null && !req.dedupKey().isBlank() ? req.dedupKey().trim()
                : category.name() + ":" + service + ":" + (req.sagaId() == null ? "global" : req.sagaId());
        return toItem(upsertInTx(
                category, severity,
                service,
                dedupKey,
                title,
                title,
                req.correlationId(),
                req.sagaId(),
                req.orderId(),
                outboxId,
                inboxId,
                compId,
                req.retryCount(),
                req.error()
        ));
    }

    private Incident upsertInTx(
            IncidentFailureCategory category,
            IncidentSeverity severity,
            String affectedService,
            String dedupKey,
            String title,
            String summary,
            String correlationId,
            UUID sagaId,
            UUID orderId,
            UUID outboxEventId,
            UUID inboxEventId,
            UUID compensationId,
            int retryCount,
            String error
    ) {
        return incidentRepository.findFirstForUpdateByDedupKeyAndStatusIn(dedupKey, ACTIVE_STATUSES)
                .map(existing -> {
                    existing.recordOccurrence(severity, correlationId, outboxEventId, inboxEventId, compensationId, retryCount, error);
                    Incident saved = incidentRepository.save(existing);
                    actionRepository.save(IncidentAction.record(
                            saved.getId(), IncidentActionType.REOCCURRED, "SYSTEM", "system@orderflow.local",
                            error, "RECORDED", correlationId
                    ));
                    return saved;
                })
                .orElseGet(() -> {
                    Incident created = Incident.openNew(
                            title, severity, category, affectedService, dedupKey, correlationId,
                            sagaId, orderId, outboxEventId, inboxEventId, compensationId,
                            summary, error, retryCount
                    );
                    Incident saved = incidentRepository.saveAndFlush(created);
                    actionRepository.save(IncidentAction.record(
                            saved.getId(), IncidentActionType.DETECTED, "SYSTEM", "system@orderflow.local",
                            error != null ? error : summary, "RECORDED", correlationId
                    ));
                    return saved;
                });
    }

    @Transactional(readOnly = true)
    public IncidentSummaryResponse getSummary() {
        long open = incidentRepository.countByStatus(IncidentStatus.OPEN);
        long ack = incidentRepository.countByStatus(IncidentStatus.ACKNOWLEDGED);
        long resolved = incidentRepository.countByStatus(IncidentStatus.RESOLVED);
        long critOpen = incidentRepository.countByStatusInAndSeverity(ACTIVE_STATUSES, IncidentSeverity.CRITICAL);
        long highOpen = incidentRepository.countByStatusInAndSeverity(ACTIVE_STATUSES, IncidentSeverity.HIGH);
        long total = incidentRepository.count();
        long manualInterventionSagas = sagaRepository.countByStatus(SagaExecutionStatus.MANUAL_INTERVENTION_REQUIRED);
        long pendingOutbox = outboxRepository.countByStatus(OutboxStatus.PENDING)
                + outboxRepository.countByStatus(OutboxStatus.IN_PROGRESS);
        long failedOutbox = outboxRepository.countByStatus(OutboxStatus.FAILED_RETRYABLE)
                + outboxRepository.countByStatus(OutboxStatus.FAILED_TERMINAL);
        long dlqInbox = inboxRepository.countByStatus(InboxStatus.DEAD_LETTERED);
        long pendingComps = compensationRepository.countByStatusIn(List.of(
                SagaCompensationStatus.PENDING,
                SagaCompensationStatus.DISPATCHED,
                SagaCompensationStatus.FAILED_RETRYABLE
        ));
        return new IncidentSummaryResponse(
                open, ack, resolved, critOpen, highOpen, total,
                manualInterventionSagas, pendingOutbox, failedOutbox, dlqInbox, pendingComps
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<IncidentItem> listIncidents(
            IncidentStatus status,
            IncidentSeverity severity,
            IncidentFailureCategory category,
            String affectedService,
            int page,
            int size
    ) {
        PageRequest pageable = PageRequest.of(
                Math.max(0, page),
                Math.min(100, Math.max(1, size)),
                Sort.by(Sort.Direction.DESC, "lastSeenAt")
        );
        Specification<Incident> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (severity != null) {
                predicates.add(cb.equal(root.get("severity"), severity));
            }
            if (category != null) {
                predicates.add(cb.equal(root.get("failureCategory"), category));
            }
            if (affectedService != null && !affectedService.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("affectedService")), affectedService.trim().toLowerCase(Locale.ROOT)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        Page<Incident> result = incidentRepository.findAll(spec, pageable);
        Page<IncidentItem> mapped = result.map(IncidentManagementService::toItem);
        return PageResponse.of(
                mapped.getContent(), mapped.getNumber(), mapped.getSize(),
                mapped.getTotalElements(), mapped.getTotalPages(), mapped.isFirst(), mapped.isLast()
        );
    }

    @Transactional(readOnly = true)
    public IncidentDetailResponse getDetail(UUID incidentId) {
        Incident inc = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Incident not found"));
        List<IncidentActionItem> actions = actionRepository.findByIncidentIdOrderByCreatedAtAsc(incidentId).stream()
                .map(IncidentManagementService::toActionItem)
                .toList();
        return new IncidentDetailResponse(toItem(inc), actions);
    }

    @Transactional
    public IncidentItem acknowledge(UUID incidentId, String notes, ActorContext actor, String correlationId) {
        Incident inc = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Incident not found"));
        if (inc.getStatus() == IncidentStatus.RESOLVED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Resolved incidents cannot be acknowledged");
        }
        inc.acknowledge(actor.email());
        Incident saved = incidentRepository.save(inc);
        actionRepository.save(IncidentAction.record(
                saved.getId(), IncidentActionType.ACKNOWLEDGED, actor.userId(), actor.email(),
                notes != null && !notes.isBlank() ? notes.trim() : "Incident acknowledged by operator",
                "SUCCEEDED", correlationId
        ));
        return toItem(saved);
    }

    @Transactional
    public IncidentActionItem addNote(UUID incidentId, String note, ActorContext actor, String correlationId) {
        Incident inc = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Incident not found"));
        IncidentAction action = actionRepository.save(IncidentAction.record(
                inc.getId(), IncidentActionType.NOTE_ADDED, actor.userId(), actor.email(),
                note.trim(), "RECORDED", correlationId
        ));
        return toActionItem(action);
    }

    @Transactional
    public IncidentItem resolve(UUID incidentId, String resolutionSummary, ActorContext actor, String correlationId) {
        Incident inc = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Incident not found"));
        if (inc.getStatus() == IncidentStatus.RESOLVED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Incident is already resolved");
        }
        inc.resolve(actor.email(), resolutionSummary.trim());
        Incident saved = incidentRepository.save(inc);
        actionRepository.save(IncidentAction.record(
                saved.getId(), IncidentActionType.RESOLVED, actor.userId(), actor.email(),
                resolutionSummary.trim(), "SUCCEEDED", correlationId
        ));
        return toItem(saved);
    }

    public IncidentRecoverResponse executeRecovery(
            UUID incidentId,
            IncidentRecoverRequest request,
            ActorContext actor,
            String correlationId
    ) {
        Incident inc = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Incident not found"));

        IncidentRecoveryActionType type = request.actionType();
        IncidentActionType auditType = switch (type) {
            case REPLAY_OUTBOX -> IncidentActionType.RECOVER_OUTBOX_REPLAY;
            case REPLAY_DLQ -> IncidentActionType.RECOVER_DLQ_REPLAY;
            case RETRY_COMPENSATION -> IncidentActionType.RECOVER_COMPENSATION_RETRY;
        };

        UUID resolvedTarget = switch (type) {
            case REPLAY_OUTBOX -> request.targetId() != null ? request.targetId() : inc.getOutboxEventId();
            case REPLAY_DLQ -> request.targetId() != null ? request.targetId() : inc.getInboxEventId();
            case RETRY_COMPENSATION -> request.targetId() != null ? request.targetId() : inc.getCompensationId();
        };

        if (resolvedTarget == null) {
            recordActionRequiresNew(inc.getId(), auditType, actor, "Missing target reference for recovery action", "REJECTED", correlationId);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "No target ID linked to incident for " + type.name() + "; provide targetId explicitly");
        }

        try {
            return requiresNewTx.execute(status -> recoverInTransaction(incidentId, request, actor, correlationId, type,
                    auditType, resolvedTarget));
        } catch (OptimisticLockingFailureException ex) {
            recordActionRequiresNew(incidentId, auditType, actor,
                    request.reason().trim() + " -> incident changed during recovery", "REJECTED", correlationId);
            throw new BusinessException(ErrorCode.CONFLICT, "Incident changed during recovery");
        } catch (BusinessException ex) {
            recordActionRequiresNew(
                    incidentId, auditType, actor,
                    request.reason().trim() + " -> rejected: " + ex.getMessage(),
                    "REJECTED", correlationId
            );
            throw ex;
        }
    }

    private IncidentRecoverResponse recoverInTransaction(UUID incidentId, IncidentRecoverRequest request, ActorContext actor,
                                                         String correlationId, IncidentRecoveryActionType type,
                                                         IncidentActionType auditType, UUID resolvedTarget) {
        Incident incident = incidentRepository.findById(incidentId).orElseThrow();
        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Recovery blocked: incident is already RESOLVED");
        }
        String message;
        String resultingStatus;
        switch (type) {
            case REPLAY_OUTBOX -> {
                var result = eventMonitorService.replayOutboxEvent(resolvedTarget, request.reason(), actor);
                resultingStatus = result.targetStatus();
                message = result.message();
            }
            case REPLAY_DLQ -> {
                var result = eventMonitorService.replayDeadLetterInboxEvent(resolvedTarget, request.reason(), actor);
                resultingStatus = result.targetStatus();
                message = result.message();
            }
            case RETRY_COMPENSATION -> {
                OrderSagaCoordinator coordinator = sagaCoordinatorProvider.getIfAvailable();
                if (coordinator == null) {
                    throw new BusinessException(ErrorCode.CONFLICT, "Saga coordinator unavailable");
                }
                resultingStatus = coordinator.manualRetryCompensation(resolvedTarget, request.reason(), actor, correlationId);
                message = "Compensation step re-dispatched for execution";
            }
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Unsupported recovery type");
        }

        incident.incrementRetryCount();
        if (incident.getStatus() == IncidentStatus.OPEN) {
            incident.acknowledge(actor.email());
        }
        actionRepository.save(IncidentAction.record(
                incidentId, auditType, actor.userId(), actor.email(),
                request.reason().trim() + " [targetId=" + resolvedTarget + "]",
                "SUCCEEDED", correlationId
        ));
        return new IncidentRecoverResponse(incidentId, type, resolvedTarget, resultingStatus, message, Instant.now());
    }

    private void recordActionRequiresNew(
            UUID incidentId,
            IncidentActionType type,
            ActorContext actor,
            String notes,
            String outcome,
            String correlationId
    ) {
        requiresNewTx.executeWithoutResult(status -> actionRepository.save(IncidentAction.record(
                incidentId, type, actor.userId(), actor.email(), notes, outcome, correlationId
        )));
    }

    private static IncidentFailureCategory parseCategory(String raw) {
        if (raw == null || raw.isBlank()) {
            return IncidentFailureCategory.CONCURRENCY_ANOMALY;
        }
        try {
            return IncidentFailureCategory.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return IncidentFailureCategory.CONCURRENCY_ANOMALY;
        }
    }

    private static IncidentSeverity parseSeverity(String raw) {
        if (raw == null || raw.isBlank()) {
            return IncidentSeverity.HIGH;
        }
        try {
            return IncidentSeverity.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return IncidentSeverity.HIGH;
        }
    }

    private static IncidentItem toItem(Incident i) {
        return new IncidentItem(
                i.getId(), i.getIncidentCode(), i.getTitle(), i.getSeverity(), i.getStatus(),
                i.getFailureCategory(), i.getAffectedService(), i.getCorrelationId(),
                i.getSagaId(), i.getOrderId(), i.getOutboxEventId(), i.getInboxEventId(), i.getCompensationId(),
                i.getSummary(), i.getLastError(), i.getOccurrenceCount(), i.getRetryCount(),
                i.getFirstSeenAt(), i.getLastSeenAt(), i.getAcknowledgedBy(), i.getAcknowledgedAt(),
                i.getResolvedBy(), i.getResolvedAt(), i.getResolutionSummary()
        );
    }

    private static IncidentActionItem toActionItem(IncidentAction a) {
        return new IncidentActionItem(
                a.getId(), a.getActionType(), a.getActorUserId(), a.getActorEmail(),
                a.getNotes(), a.getOutcome(), a.getCorrelationId(), a.getCreatedAt()
        );
    }
}
