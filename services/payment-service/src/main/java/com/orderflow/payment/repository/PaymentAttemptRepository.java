package com.orderflow.payment.repository;

import com.orderflow.payment.domain.PaymentAttempt;
import com.orderflow.payment.domain.PaymentAttemptStatus;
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

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {

    List<PaymentAttempt> findByPaymentIdOrderByCreatedAtAsc(UUID paymentId);

    Optional<PaymentAttempt> findByIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM PaymentAttempt a WHERE a.id = :id")
    Optional<PaymentAttempt> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT a.id FROM PaymentAttempt a
            WHERE a.status IN ('PENDING', 'FAILED_RETRYABLE', 'IN_PROGRESS')
              AND a.attemptCount < a.maxAttempts
              AND (a.nextRetryAt IS NULL OR a.nextRetryAt <= :now)
              AND (a.lockedUntil IS NULL OR a.lockedUntil <= :now)
            ORDER BY a.createdAt ASC
            """)
    List<UUID> findDueAttemptIds(@Param("now") Instant now, Pageable pageable);

    long countByStatusIn(Collection<PaymentAttemptStatus> statuses);
}
