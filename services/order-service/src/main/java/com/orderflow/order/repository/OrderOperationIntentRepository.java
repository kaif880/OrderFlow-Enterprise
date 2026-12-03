package com.orderflow.order.repository;

import com.orderflow.order.domain.OperationIntentStatus;
import com.orderflow.order.domain.OrderOperationIntent;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderOperationIntentRepository extends JpaRepository<OrderOperationIntent, UUID> {

    List<OrderOperationIntent> findByOrderIdOrderByCreatedAtAsc(UUID orderId);

    Optional<OrderOperationIntent> findByIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM OrderOperationIntent i WHERE i.id = :id")
    Optional<OrderOperationIntent> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT i.id FROM OrderOperationIntent i
            WHERE i.status IN ('PENDING', 'FAILED_RETRYABLE', 'IN_PROGRESS')
              AND i.attemptCount < i.maxAttempts
              AND (i.nextRetryAt IS NULL OR i.nextRetryAt <= :now)
              AND (i.lockedUntil IS NULL OR i.lockedUntil <= :now)
            ORDER BY i.createdAt ASC
            """)
    List<UUID> findDueIntentIds(@Param("now") Instant now, Pageable pageable);

    long countByStatusIn(Collection<OperationIntentStatus> statuses);
}
