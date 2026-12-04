package com.orderflow.order.repository;

import com.orderflow.order.domain.SagaCompensation;
import com.orderflow.order.domain.SagaCompensationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SagaCompensationRepository extends JpaRepository<SagaCompensation, UUID> {

    List<SagaCompensation> findBySagaIdOrderByCreatedAtAsc(UUID sagaId);

    Optional<SagaCompensation> findByIdempotencyKey(String idempotencyKey);

    long countByStatusIn(List<SagaCompensationStatus> statuses);

    @Query("SELECT s.orderId FROM SagaCompensation c JOIN SagaInstance s ON s.id = c.sagaId WHERE c.id = :id")
    Optional<UUID> findOrderId(@Param("id") UUID id);

    @Query("""
            SELECT c.id AS id, s.orderId AS orderId FROM SagaCompensation c
            JOIN SagaInstance s ON s.id = c.sagaId
            WHERE c.status IN ('PENDING', 'DISPATCHED', 'FAILED_RETRYABLE')
              AND (c.nextRetryAt IS NULL OR c.nextRetryAt <= :now)
            ORDER BY s.orderId, c.id
            """)
    List<DueCompensation> findDueCompensations(@Param("now") Instant now);

    interface DueCompensation {
        UUID getId();
        UUID getOrderId();
    }
}
