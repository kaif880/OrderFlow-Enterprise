package com.orderflow.common.messaging;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InboxEventRepository extends JpaRepository<InboxEventEntity, UUID> {

    Optional<InboxEventEntity> findByEventId(UUID eventId);

    List<InboxEventEntity> findBySagaIdOrderByReceivedAtAsc(UUID sagaId);

    Page<InboxEventEntity> findByStatusInOrderByReceivedAtDesc(List<InboxStatus> statuses, Pageable pageable);

    long countByStatus(InboxStatus status);
}
