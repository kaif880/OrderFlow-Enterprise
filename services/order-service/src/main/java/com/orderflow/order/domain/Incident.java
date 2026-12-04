package com.orderflow.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Entity
@Table(name = "incidents")
public class Incident {

    private static final DateTimeFormatter CODE_DAY = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    @Id
    private UUID id;

    @Column(name = "incident_code", nullable = false, length = 40, unique = true)
    private String incidentCode;

    @Column(nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private IncidentSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private IncidentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_category", nullable = false, length = 48)
    private IncidentFailureCategory failureCategory;

    @Column(name = "affected_service", nullable = false, length = 64)
    private String affectedService;

    @Column(name = "dedup_key", nullable = false, length = 255)
    private String dedupKey;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "saga_id")
    private UUID sagaId;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(name = "outbox_event_id")
    private UUID outboxEventId;

    @Column(name = "inbox_event_id")
    private UUID inboxEventId;

    @Column(name = "compensation_id")
    private UUID compensationId;

    @Column(nullable = false, length = 1000)
    private String summary;

    @Column(name = "last_error", length = 2000)
    private String lastError;

    @Column(name = "occurrence_count", nullable = false)
    private int occurrenceCount;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "acknowledged_by", length = 160)
    private String acknowledgedBy;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "resolved_by", length = 160)
    private String resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_summary", length = 1000)
    private String resolutionSummary;

    @Version
    private long version;

    protected Incident() {
    }

    public static Incident openNew(
            String title,
            IncidentSeverity severity,
            IncidentFailureCategory failureCategory,
            String affectedService,
            String dedupKey,
            String correlationId,
            UUID sagaId,
            UUID orderId,
            UUID outboxEventId,
            UUID inboxEventId,
            UUID compensationId,
            String summary,
            String lastError,
            int retryCount
    ) {
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        Incident inc = new Incident();
        inc.id = id;
        inc.incidentCode = "INC-" + CODE_DAY.format(now) + "-" + id.toString().substring(0, 6).toUpperCase();
        inc.title = truncate(title, 200);
        inc.severity = severity != null ? severity : IncidentSeverity.HIGH;
        inc.status = IncidentStatus.OPEN;
        inc.failureCategory = failureCategory;
        inc.affectedService = truncate(affectedService, 64);
        inc.dedupKey = truncate(dedupKey, 255);
        inc.correlationId = truncate(correlationId, 128);
        inc.sagaId = sagaId;
        inc.orderId = orderId;
        inc.outboxEventId = outboxEventId;
        inc.inboxEventId = inboxEventId;
        inc.compensationId = compensationId;
        inc.summary = truncate(summary != null && !summary.isBlank() ? summary : title, 1000);
        inc.lastError = truncate(lastError, 2000);
        inc.occurrenceCount = 1;
        inc.retryCount = Math.max(0, retryCount);
        inc.firstSeenAt = now;
        inc.lastSeenAt = now;
        return inc;
    }

    public void recordOccurrence(
            IncidentSeverity incomingSeverity,
            String correlationId,
            UUID outboxEventId,
            UUID inboxEventId,
            UUID compensationId,
            int latestRetryCount,
            String error
    ) {
        this.occurrenceCount += 1;
        this.retryCount = Math.max(this.retryCount, Math.max(0, latestRetryCount));
        if (incomingSeverity != null && incomingSeverity.ordinal() > this.severity.ordinal()) {
            this.severity = incomingSeverity;
        }
        if (correlationId != null && !correlationId.isBlank()) {
            this.correlationId = truncate(correlationId, 128);
        }
        if (outboxEventId != null && this.outboxEventId == null) {
            this.outboxEventId = outboxEventId;
        }
        if (inboxEventId != null && this.inboxEventId == null) {
            this.inboxEventId = inboxEventId;
        }
        if (compensationId != null && this.compensationId == null) {
            this.compensationId = compensationId;
        }
        if (error != null && !error.isBlank()) {
            this.lastError = truncate(error, 2000);
        }
        this.lastSeenAt = Instant.now();
    }

    public void acknowledge(String actorEmail) {
        if (this.status == IncidentStatus.OPEN) {
            this.status = IncidentStatus.ACKNOWLEDGED;
            this.acknowledgedBy = truncate(actorEmail, 160);
            this.acknowledgedAt = Instant.now();
        }
    }

    public void incrementRetryCount() {
        this.retryCount += 1;
        this.lastSeenAt = Instant.now();
    }

    public void resolve(String actorEmail, String resolutionSummary) {
        this.status = IncidentStatus.RESOLVED;
        this.resolvedBy = truncate(actorEmail, 160);
        this.resolvedAt = Instant.now();
        this.resolutionSummary = truncate(resolutionSummary, 1000);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    public UUID getId() { return id; }
    public String getIncidentCode() { return incidentCode; }
    public String getTitle() { return title; }
    public IncidentSeverity getSeverity() { return severity; }
    public IncidentStatus getStatus() { return status; }
    public IncidentFailureCategory getFailureCategory() { return failureCategory; }
    public String getAffectedService() { return affectedService; }
    public String getDedupKey() { return dedupKey; }
    public String getCorrelationId() { return correlationId; }
    public UUID getSagaId() { return sagaId; }
    public UUID getOrderId() { return orderId; }
    public UUID getOutboxEventId() { return outboxEventId; }
    public UUID getInboxEventId() { return inboxEventId; }
    public UUID getCompensationId() { return compensationId; }
    public String getSummary() { return summary; }
    public String getLastError() { return lastError; }
    public int getOccurrenceCount() { return occurrenceCount; }
    public int getRetryCount() { return retryCount; }
    public Instant getFirstSeenAt() { return firstSeenAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public String getAcknowledgedBy() { return acknowledgedBy; }
    public Instant getAcknowledgedAt() { return acknowledgedAt; }
    public String getResolvedBy() { return resolvedBy; }
    public Instant getResolvedAt() { return resolvedAt; }
    public String getResolutionSummary() { return resolutionSummary; }
}
