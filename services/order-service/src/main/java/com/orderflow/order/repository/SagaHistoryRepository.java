package com.orderflow.order.repository;

import com.orderflow.order.domain.SagaHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SagaHistoryRepository extends JpaRepository<SagaHistory, UUID> {

    List<SagaHistory> findBySagaIdOrderByOccurredAtAsc(UUID sagaId);
}
