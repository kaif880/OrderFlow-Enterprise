package com.orderflow.order.repository;

import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.domain.SagaInstance;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SagaInstanceRepository extends JpaRepository<SagaInstance, UUID> {

    Optional<SagaInstance> findTopByOrderIdOrderByStartedAtDesc(UUID orderId);

    Page<SagaInstance> findAllByOrderByStartedAtDesc(Pageable pageable);

    Page<SagaInstance> findByStatusOrderByStartedAtDesc(SagaExecutionStatus status, Pageable pageable);

    long countByStatus(SagaExecutionStatus status);

    long countByStatusIn(List<SagaExecutionStatus> statuses);

    @Query("""
            SELECT s.id AS id, s.orderId AS orderId FROM SagaInstance s
            WHERE s.status IN :statuses AND s.updatedAt < :cutoff
            ORDER BY s.orderId, s.id
            """)
    List<StaleSaga> findStaleSagas(@Param("statuses") List<SagaExecutionStatus> statuses, @Param("cutoff") Instant cutoff);

    interface StaleSaga {
        UUID getId();
        UUID getOrderId();
    }
}
