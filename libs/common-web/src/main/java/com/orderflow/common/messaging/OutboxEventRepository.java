package com.orderflow.common.messaging;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OutboxEventEntity o WHERE o.id = :id")
    Optional<OutboxEventEntity> findByIdForUpdate(@Param("id") UUID id);
}
