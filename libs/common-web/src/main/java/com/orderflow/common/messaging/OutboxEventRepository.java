package com.orderflow.common.messaging;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEventEntity, UUID> {

    Optional<OutboxEventEntity> findByEventId(UUID eventId);

    List<OutboxEventEntity> findBySagaIdOrderByCreatedAtAsc(UUID sagaId);

    Page<OutboxEventEntity> findByStatusOrderByCreatedAtDesc(OutboxStatus status, Pageable pageable);

    Page<OutboxEventEntity> findByStatusInOrderByCreatedAtDesc(List<OutboxStatus> statuses, Pageable pageable);

    long countByStatus(OutboxStatus status);

    long countByStatusIn(List<OutboxStatus> statuses);

    @Query("""
            SELECT o FROM OutboxEventEntity o
            WHERE (o.status IN ('PENDING', 'FAILED_RETRYABLE') AND (o.nextRetryAt IS NULL OR o.nextRetryAt <= :now))
               OR (o.status = 'IN_PROGRESS' AND o.lockedUntil IS NOT NULL AND o.lockedUntil <= :now)
            ORDER BY o.createdAt ASC
            """)
    List<OutboxEventEntity> findDueEvents(@Param("now") Instant now, Pageable pageable);
}
