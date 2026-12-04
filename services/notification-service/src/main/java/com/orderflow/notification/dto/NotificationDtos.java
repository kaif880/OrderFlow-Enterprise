package com.orderflow.notification.dto;

import com.orderflow.notification.domain.NotificationChannel;
import com.orderflow.notification.domain.NotificationStatus;
import com.orderflow.notification.domain.NotificationType;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class NotificationDtos {

    private NotificationDtos() {
    }

    public record NotificationSummaryResponse(
            long totalNotifications,
            long deliveredCount,
            long unreadCount
    ) {
    }

    public record NotificationItemResponse(
            UUID id,
            String notificationNumber,
            UUID eventId,
            UUID sagaId,
            UUID orderId,
            String orderNumber,
            UUID paymentId,
            String recipientEmail,
            NotificationType notificationType,
            NotificationChannel channel,
            NotificationStatus status,
            String severity,
            String subject,
            String messageBody,
            String correlationId,
            Instant deliveredAt,
            Instant readAt,
            Instant createdAt
    ) {
    }

    public record DeliveryAttemptItem(
            UUID id,
            String providerName,
            NotificationChannel channel,
            NotificationStatus status,
            String providerMessageRef,
            String errorMessage,
            Instant attemptedAt
    ) {
    }

    public record NotificationDetailResponse(
            NotificationItemResponse notification,
            List<DeliveryAttemptItem> attempts
    ) {
    }
}
