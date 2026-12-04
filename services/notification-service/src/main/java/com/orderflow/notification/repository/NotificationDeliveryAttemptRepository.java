package com.orderflow.notification.repository;

import com.orderflow.notification.domain.NotificationDeliveryAttempt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface NotificationDeliveryAttemptRepository extends JpaRepository<NotificationDeliveryAttempt, UUID> {

    List<NotificationDeliveryAttempt> findByNotificationIdOrderByAttemptedAtAsc(UUID notificationId);
}
