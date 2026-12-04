package com.orderflow.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_delivery_attempts")
public class NotificationDeliveryAttempt {

    @Id
    private UUID id;

    @Column(name = "notification_id", nullable = false)
    private UUID notificationId;

    @Column(name = "provider_name", nullable = false, length = 64)
    private String providerName;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 32)
    private NotificationChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private NotificationStatus status;

    @Column(name = "provider_message_ref", length = 128)
    private String providerMessageRef;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    @Column(name = "attempted_at", nullable = false, updatable = false)
    private Instant attemptedAt;

    protected NotificationDeliveryAttempt() {
    }

    public static NotificationDeliveryAttempt succeeded(UUID notificationId, String providerName, NotificationChannel channel, String ref) {
        NotificationDeliveryAttempt a = new NotificationDeliveryAttempt();
        a.id = UUID.randomUUID();
        a.notificationId = notificationId;
        a.providerName = providerName;
        a.channel = channel;
        a.status = NotificationStatus.DELIVERED;
        a.providerMessageRef = ref;
        return a;
    }

    @PrePersist
    void onCreate() {
        if (attemptedAt == null) attemptedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getNotificationId() { return notificationId; }
    public String getProviderName() { return providerName; }
    public NotificationChannel getChannel() { return channel; }
    public NotificationStatus getStatus() { return status; }
    public String getProviderMessageRef() { return providerMessageRef; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getAttemptedAt() { return attemptedAt; }
}
