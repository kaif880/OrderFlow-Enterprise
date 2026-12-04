package com.orderflow.notification.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.NotificationEventPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.notification.domain.NotificationChannel;
import com.orderflow.notification.domain.NotificationDeliveryAttempt;
import com.orderflow.notification.domain.NotificationEntity;
import com.orderflow.notification.domain.NotificationStatus;
import com.orderflow.notification.domain.NotificationType;
import com.orderflow.notification.dto.NotificationDtos.DeliveryAttemptItem;
import com.orderflow.notification.dto.NotificationDtos.NotificationDetailResponse;
import com.orderflow.notification.dto.NotificationDtos.NotificationItemResponse;
import com.orderflow.notification.dto.NotificationDtos.NotificationSummaryResponse;
import com.orderflow.notification.repository.NotificationDeliveryAttemptRepository;
import com.orderflow.notification.repository.NotificationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Deduplicates and delivers In-App + Simulated Email notifications without paid external providers.
 */
@Service
public class NotificationProcessingService {

    private static final String SIMULATED_EMAIL_PROVIDER = "ORDERFLOW_SIM_SMTP";
    private static final String IN_APP_PROVIDER = "ORDERFLOW_IN_APP_HUB";

    private final NotificationRepository notificationRepository;
    private final NotificationDeliveryAttemptRepository attemptRepository;

    public NotificationProcessingService(
            NotificationRepository notificationRepository,
            NotificationDeliveryAttemptRepository attemptRepository
    ) {
        this.notificationRepository = notificationRepository;
        this.attemptRepository = attemptRepository;
    }

    @Transactional
    public void processOrderLifecycleNotification(OrderFlowEventEnvelope<NotificationEventPayload> envelope) {
        if (notificationRepository.findByEventId(envelope.eventId()).isPresent()) {
            return;
        }
        NotificationEventPayload p = envelope.payload();
        NotificationType type = parseType(p.notificationType());
        deliverAndPersist(
                envelope.eventId(),
                p.sagaId(),
                p.orderId(),
                p.orderNumber(),
                p.paymentId(),
                p.recipientUserId(),
                p.recipientEmail(),
                type,
                p.severity(),
                p.subject(),
                p.message(),
                envelope.correlationId()
        );
    }

    @Transactional
    public void processPaymentEventNotification(OrderFlowEventEnvelope<PaymentEventPayload> envelope) {
        if (notificationRepository.findByEventId(envelope.eventId()).isPresent()) {
            return;
        }
        PaymentEventPayload p = envelope.payload();
        NotificationType type;
        String severity;
        String subject;
        String message;
        if (EventTypes.PAYMENT_REFUNDED.equals(envelope.eventType())) {
            type = NotificationType.PAYMENT_REFUNDED;
            severity = p.compensationRefund() ? "WARNING" : "INFO";
            subject = (p.compensationRefund() ? "Automatic compensation refund completed for " : "Refund completed for ") + p.orderNumber();
            message = "Payment " + p.paymentNumber() + " refunded " + p.refundedAmount() + " " + p.currency()
                    + (p.compensationRefund() ? " (automatic Saga compensation)." : ".");
        } else if (EventTypes.PAYMENT_REFUND_FAILED.equals(envelope.eventType())) {
            type = NotificationType.SAGA_RECOVERY_ALERT;
            severity = "CRITICAL";
            subject = "Refund recovery required for " + p.orderNumber();
            message = "Refund failed for " + p.paymentNumber() + ": " + p.failureReason();
        } else if (EventTypes.PAYMENT_FAILED.equals(envelope.eventType())) {
            type = NotificationType.PAYMENT_FAILED;
            severity = "ERROR";
            subject = "Payment declined/failed for " + p.orderNumber();
            message = "Payment " + p.paymentNumber() + " failed: " + (p.failureReason() != null ? p.failureReason() : p.failureCode());
        } else {
            // Other payment events (AUTHORIZED/CAPTURED/VOIDED) are handled via Saga lifecycle notifications
            return;
        }

        String recipient = (p.actorEmail() != null && !p.actorEmail().isBlank()) ? p.actorEmail() : "finance@orderflow.local";
        deliverAndPersist(
                envelope.eventId(),
                p.sagaId(),
                p.orderId(),
                p.orderNumber(),
                p.paymentId(),
                p.actorUserId(),
                recipient,
                type,
                severity,
                subject,
                message,
                envelope.correlationId()
        );
    }

    private void deliverAndPersist(
            UUID eventId,
            UUID sagaId,
            UUID orderId,
            String orderNumber,
            UUID paymentId,
            String recipientUserId,
            String recipientEmail,
            NotificationType type,
            String severity,
            String subject,
            String message,
            String correlationId
    ) {
        NotificationEntity entity = notificationRepository.save(NotificationEntity.createDelivered(
                eventId, sagaId, orderId, orderNumber, paymentId,
                recipientUserId, recipientEmail, type, NotificationChannel.IN_APP,
                severity, subject, message, correlationId
        ));
        attemptRepository.save(NotificationDeliveryAttempt.succeeded(
                entity.getId(), IN_APP_PROVIDER, NotificationChannel.IN_APP,
                "INAPP-" + entity.getId().toString().substring(0, 8).toUpperCase(Locale.ROOT)
        ));
        attemptRepository.save(NotificationDeliveryAttempt.succeeded(
                entity.getId(), SIMULATED_EMAIL_PROVIDER, NotificationChannel.SIMULATED_EMAIL,
                "SMTP-SIM-" + entity.getId().toString().substring(0, 8).toUpperCase(Locale.ROOT)
        ));
    }

    @Transactional(readOnly = true)
    public NotificationSummaryResponse getSummary() {
        return new NotificationSummaryResponse(
                notificationRepository.count(),
                notificationRepository.countByStatus(NotificationStatus.DELIVERED),
                notificationRepository.countByReadAtIsNull()
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<NotificationItemResponse> listNotifications(NotificationType type, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<NotificationEntity> res = type != null
                ? notificationRepository.findByNotificationTypeOrderByCreatedAtDesc(type, pageable)
                : notificationRepository.findAllByOrderByCreatedAtDesc(pageable);
        Page<NotificationItemResponse> mapped = res.map(NotificationProcessingService::toItem);
        return PageResponse.of(mapped.getContent(), mapped.getNumber(), mapped.getSize(),
                mapped.getTotalElements(), mapped.getTotalPages(), mapped.isFirst(), mapped.isLast());
    }

    @Transactional(readOnly = true)
    public NotificationDetailResponse getDetail(UUID notificationId) {
        NotificationEntity entity = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Notification not found"));
        List<DeliveryAttemptItem> attempts = attemptRepository.findByNotificationIdOrderByAttemptedAtAsc(notificationId)
                .stream()
                .map(a -> new DeliveryAttemptItem(a.getId(), a.getProviderName(), a.getChannel(),
                        a.getStatus(), a.getProviderMessageRef(), a.getErrorMessage(), a.getAttemptedAt()))
                .toList();
        return new NotificationDetailResponse(toItem(entity), attempts);
    }

    @Transactional
    public NotificationItemResponse markAsRead(UUID notificationId) {
        NotificationEntity entity = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Notification not found"));
        entity.markRead();
        return toItem(notificationRepository.save(entity));
    }

    private static NotificationType parseType(String raw) {
        try {
            return NotificationType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            return NotificationType.SAGA_RECOVERY_ALERT;
        }
    }

    private static NotificationItemResponse toItem(NotificationEntity n) {
        return new NotificationItemResponse(
                n.getId(), n.getNotificationNumber(), n.getEventId(), n.getSagaId(),
                n.getOrderId(), n.getOrderNumber(), n.getPaymentId(), n.getRecipientEmail(),
                n.getNotificationType(), n.getChannel(), n.getStatus(), n.getSeverity(),
                n.getSubject(), n.getMessageBody(), n.getCorrelationId(),
                n.getDeliveredAt(), n.getReadAt(), n.getCreatedAt()
        );
    }
}
