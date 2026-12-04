package com.orderflow.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "notifications")
public class NotificationEntity {

    private static final DateTimeFormatter NUM_DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    @Id
    private UUID id;

    @Column(name = "notification_number", nullable = false, unique = true, length = 64)
    private String notificationNumber;

    @Column(name = "event_id", nullable = false, unique = true)
    private UUID eventId;

    @Column(name = "saga_id")
    private UUID sagaId;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "order_number", nullable = false, length = 64)
    private String orderNumber;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "recipient_user_id", length = 64)
    private String recipientUserId;

    @Column(name = "recipient_email", nullable = false, length = 255)
    private String recipientEmail;

    @Enumerated(EnumType.STRING)
    @Column(name = "notification_type", nullable = false, length = 48)
    private NotificationType notificationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 32)
    private NotificationChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private NotificationStatus status;

    @Column(name = "severity", nullable = false, length = 24)
    private String severity;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    @Column(name = "message_body", nullable = false, length = 2000)
    private String messageBody;

    @Column(name = "correlation_id", nullable = false, length = 128)
    private String correlationId;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "read_at")
    private Instant readAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected NotificationEntity() {
    }

    public static NotificationEntity createDelivered(
            UUID eventId,
            UUID sagaId,
            UUID orderId,
            String orderNumber,
            UUID paymentId,
            String recipientUserId,
            String recipientEmail,
            NotificationType type,
            NotificationChannel channel,
            String severity,
            String subject,
            String messageBody,
            String correlationId
    ) {
        NotificationEntity n = new NotificationEntity();
        n.id = UUID.randomUUID();
        n.notificationNumber = "NTF-" + NUM_DATE.format(Instant.now()) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        n.eventId = eventId;
        n.sagaId = sagaId;
        n.orderId = orderId;
        n.orderNumber = orderNumber;
        n.paymentId = paymentId;
        n.recipientUserId = recipientUserId;
        n.recipientEmail = recipientEmail;
        n.notificationType = type;
        n.channel = channel;
        n.status = NotificationStatus.DELIVERED;
        n.severity = severity != null ? severity : "INFO";
        n.subject = subject.length() > 255 ? subject.substring(0, 255) : subject;
        n.messageBody = messageBody.length() > 2000 ? messageBody.substring(0, 2000) : messageBody;
        n.correlationId = correlationId;
        n.deliveredAt = Instant.now();
        return n;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markRead() {
        if (this.readAt == null) {
            this.readAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public String getNotificationNumber() { return notificationNumber; }
    public UUID getEventId() { return eventId; }
    public UUID getSagaId() { return sagaId; }
    public UUID getOrderId() { return orderId; }
    public String getOrderNumber() { return orderNumber; }
    public UUID getPaymentId() { return paymentId; }
    public String getRecipientUserId() { return recipientUserId; }
    public String getRecipientEmail() { return recipientEmail; }
    public NotificationType getNotificationType() { return notificationType; }
    public NotificationChannel getChannel() { return channel; }
    public NotificationStatus getStatus() { return status; }
    public String getSeverity() { return severity; }
    public String getSubject() { return subject; }
    public String getMessageBody() { return messageBody; }
    public String getCorrelationId() { return correlationId; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getReadAt() { return readAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
