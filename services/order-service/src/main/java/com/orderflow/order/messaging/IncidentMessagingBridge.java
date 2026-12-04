package com.orderflow.order.messaging;

import com.orderflow.common.contract.ResilienceDtos.InternalIncidentReportRequest;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.messaging.MessagingFailureCallback;
import com.orderflow.order.domain.IncidentFailureCategory;
import com.orderflow.order.domain.IncidentSeverity;
import com.orderflow.order.service.IncidentManagementService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Bridges outbox/inbox failures, Resilience4j circuit breaker transitions,
 * and cross-service RabbitMQ incident events into the persistent Incident Management registry.
 */
@Component
public class IncidentMessagingBridge implements MessagingFailureCallback {

    private static final Logger log = LoggerFactory.getLogger(IncidentMessagingBridge.class);

    private final IncidentManagementService incidentService;
    private final ObjectProvider<CircuitBreakerRegistry> circuitBreakerRegistryProvider;

    public IncidentMessagingBridge(
            IncidentManagementService incidentService,
            ObjectProvider<CircuitBreakerRegistry> circuitBreakerRegistryProvider
    ) {
        this.incidentService = incidentService;
        this.circuitBreakerRegistryProvider = circuitBreakerRegistryProvider;
    }

    @PostConstruct
    void registerCircuitBreakerListeners() {
        CircuitBreakerRegistry registry = circuitBreakerRegistryProvider.getIfAvailable();
        if (registry == null) {
            return;
        }
        attachListener(registry.circuitBreaker("inventory-service"));
        attachListener(registry.circuitBreaker("payment-service"));
        registry.getEventPublisher().onEntryAdded(added -> attachListener(added.getAddedEntry()));
    }

    private void attachListener(CircuitBreaker cb) {
        cb.getEventPublisher().onStateTransition(event -> {
            if (event.getStateTransition().getToState() == CircuitBreaker.State.OPEN) {
                try {
                    incidentService.reportOrDeduplicate(
                            IncidentFailureCategory.CIRCUIT_BREAKER_OPEN,
                            IncidentSeverity.HIGH,
                            cb.getName(),
                            "CB_OPEN:order-service:" + cb.getName(),
                            "Circuit breaker OPEN for " + cb.getName(),
                            "Order Service circuit breaker transitioned to " + event.getStateTransition(),
                            null, null, null, null, null, null, 0,
                            "State transition: " + event.getStateTransition()
                    );
                } catch (Exception ex) {
                    log.warn("Non-fatal failure recording CB OPEN incident for {}: {}", cb.getName(), ex.getMessage());
                }
            }
        });
    }

    @Override
    public void onFailure(
            String failureCategory,
            String severity,
            String serviceName,
            UUID sagaId,
            String aggregateId,
            String correlationId,
            UUID recordId,
            UUID eventId,
            int attemptCount,
            String error
    ) {
        IncidentFailureCategory cat = parseCategory(failureCategory);
        IncidentSeverity sev = parseSeverity(severity);
        UUID orderId = tryParseUuid(aggregateId);
        UUID outboxId = (cat == IncidentFailureCategory.BROKER_OUTAGE || cat == IncidentFailureCategory.OUTBOX_EXHAUSTED)
                ? recordId : null;
        UUID inboxId = cat == IncidentFailureCategory.DLQ_POISON_EVENT ? recordId : null;
        String dedupKey = cat.name() + ":" + serviceName + ":" + (recordId != null ? recordId : (eventId != null ? eventId : "broker"));
        String title = cat.name() + " in " + serviceName;
        String summary = "Persistent messaging failure detected (eventId=" + eventId + ", attempts=" + attemptCount + ")";

        incidentService.reportOrDeduplicate(
                cat, sev, serviceName, dedupKey, title, summary,
                correlationId, sagaId, orderId, outboxId, inboxId, null, attemptCount, error
        );
    }

    public void onIncidentEvent(OrderFlowEventEnvelope<InternalIncidentReportRequest> envelope) {
        InternalIncidentReportRequest payload = envelope.payload();
        if (payload == null) {
            return;
        }
        incidentService.recordExternalReport(payload);
    }

    private static IncidentFailureCategory parseCategory(String raw) {
        if (raw == null) return IncidentFailureCategory.CONCURRENCY_ANOMALY;
        try {
            return IncidentFailureCategory.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return IncidentFailureCategory.CONCURRENCY_ANOMALY;
        }
    }

    private static IncidentSeverity parseSeverity(String raw) {
        if (raw == null) return IncidentSeverity.HIGH;
        try {
            return IncidentSeverity.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return IncidentSeverity.HIGH;
        }
    }

    private static UUID tryParseUuid(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return UUID.fromString(s.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
