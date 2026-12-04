package com.orderflow.common.messaging;

import com.orderflow.common.contract.ResilienceDtos.InternalIncidentReportRequest;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Persists downstream worker incident reports to the local outbox
 * (Inventory, Payment, Notification) to report DLQ/outbox/circuit-breaker faults to Order Service.
 */
public class RabbitIncidentPublisherCallback implements MessagingFailureCallback {

    private static final Logger log = LoggerFactory.getLogger(RabbitIncidentPublisherCallback.class);

    private final String serviceName;
    private final ObjectProvider<OutboxEventRecorder> recorderProvider;
    private final TransactionTemplate incidentTransaction;

    public RabbitIncidentPublisherCallback(
            String serviceName,
            ObjectProvider<OutboxEventRecorder> recorderProvider,
            PlatformTransactionManager transactionManager
    ) {
        this.serviceName = serviceName;
        this.recorderProvider = recorderProvider;
        this.incidentTransaction = new TransactionTemplate(transactionManager);
        this.incidentTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public void onFailure(
            String failureCategory,
            String severity,
            String sourceService,
            UUID sagaId,
            String aggregateId,
            String correlationId,
            UUID recordId,
            UUID eventId,
            int attemptCount,
            String error
    ) {
        String effectiveService = (sourceService != null && !sourceService.isBlank()) ? sourceService : serviceName;
        String dedupKey = failureCategory + ":" + effectiveService + ":"
                + (recordId != null ? recordId : (eventId != null ? eventId : "global"));
        String title = failureCategory + " in " + effectiveService;
        publishIncident(new InternalIncidentReportRequest(
                failureCategory,
                severity,
                effectiveService,
                dedupKey,
                correlationId,
                sagaId,
                null,
                recordId,
                eventId,
                attemptCount,
                title,
                error
        ));
    }

    public void publishIncident(InternalIncidentReportRequest req) {
        OutboxEventRecorder recorder = recorderProvider.getIfAvailable();
        if (recorder == null) {
            return;
        }
        try {
            String corr = (req.correlationId() != null && !req.correlationId().isBlank())
                    ? req.correlationId() : UUID.randomUUID().toString();
            String aggregate = req.sagaId() != null ? req.sagaId().toString() : req.affectedService();
            OrderFlowEventEnvelope<InternalIncidentReportRequest> envelope = OrderFlowEventEnvelope.of(
                    EventTypes.SYSTEM_INCIDENT_REPORTED,
                    corr,
                    null,
                    req.sagaId(),
                    aggregate,
                    serviceName,
                    req
            );
            incidentTransaction.executeWithoutResult(status -> recorder.record(
                    MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_INCIDENT_REPORTED, "INCIDENT", envelope));
        } catch (RuntimeException ex) {
            log.warn("Incident outbox write failed [service={}, category={}]: {}",
                    serviceName, req.failureCategory(), ex.getClass().getSimpleName());
        }
    }
}
