package com.orderflow.order.repository;

import com.orderflow.order.domain.Incident;
import com.orderflow.order.domain.IncidentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentRepository extends JpaRepository<Incident, UUID>, JpaSpecificationExecutor<Incident> {

    Optional<Incident> findFirstByDedupKeyAndStatusIn(String dedupKey, List<IncidentStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT i FROM Incident i
            WHERE i.dedupKey = :dedupKey
              AND i.status IN :statuses
            ORDER BY i.firstSeenAt ASC
            """)
    Optional<Incident> findFirstForUpdateByDedupKeyAndStatusIn(
            @Param("dedupKey") String dedupKey,
            @Param("statuses") List<IncidentStatus> statuses
    );

    long countByStatus(IncidentStatus status);

    long countByStatusInAndSeverity(List<IncidentStatus> statuses, com.orderflow.order.domain.IncidentSeverity severity);
}
