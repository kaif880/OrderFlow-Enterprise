package com.orderflow.common.messaging;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InboxEventRepository extends JpaRepository<InboxEventEntity, UUID> {

    Optional<InboxEventEntity> findByEventId(UUID eventId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM InboxEventEntity i WHERE i.eventId = :eventId")
    Optional<InboxEventEntity> findByEventIdForUpdate(@Param("eventId") UUID eventId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM InboxEventEntity i WHERE i.id = :id")
    Optional<InboxEventEntity> findByIdForUpdate(@Param("id") UUID id);

    @Modifying
    @Query(value = """
            INSERT INTO inbox_events (id, event_id, event_type, consumer_name, saga_id, aggregate_id, correlation_id,
                                      status, attempt_count, max_attempts, payload_json, received_at, updated_at)
            VALUES (:id, :eventId, :eventType, :consumer, :sagaId, :aggregateId, :correlationId,
                    'PROCESSING', 0, :maxAttempts, :payload, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("id") UUID id, @Param("eventId") UUID eventId, @Param("eventType") String eventType,
                        @Param("consumer") String consumer, @Param("sagaId") UUID sagaId,
                        @Param("aggregateId") String aggregateId, @Param("correlationId") String correlationId,
                        @Param("maxAttempts") int maxAttempts, @Param("payload") String payload);

    List<InboxEventEntity> findBySagaIdOrderByReceivedAtAsc(UUID sagaId);

    Page<InboxEventEntity> findByStatusInOrderByReceivedAtDesc(List<InboxStatus> statuses, Pageable pageable);

    long countByStatus(InboxStatus status);
}
