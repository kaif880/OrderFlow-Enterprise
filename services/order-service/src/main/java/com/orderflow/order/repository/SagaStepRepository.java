package com.orderflow.order.repository;

import com.orderflow.order.domain.SagaStep;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SagaStepRepository extends JpaRepository<SagaStep, UUID> {

    List<SagaStep> findBySagaIdOrderByStepOrderAsc(UUID sagaId);

    Optional<SagaStep> findByIdempotencyKey(String idempotencyKey);
}
