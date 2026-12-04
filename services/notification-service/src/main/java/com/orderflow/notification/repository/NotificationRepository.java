package com.orderflow.notification.repository;

import com.orderflow.notification.domain.NotificationEntity;
import com.orderflow.notification.domain.NotificationStatus;
import com.orderflow.notification.domain.NotificationType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<NotificationEntity, UUID> {

    Optional<NotificationEntity> findByEventId(UUID eventId);

    Page<NotificationEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<NotificationEntity> findByNotificationTypeOrderByCreatedAtDesc(NotificationType type, Pageable pageable);

    long countByStatus(NotificationStatus status);

    long countByReadAtIsNull();
}
