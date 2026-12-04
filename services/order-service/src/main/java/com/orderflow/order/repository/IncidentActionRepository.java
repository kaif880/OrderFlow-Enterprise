package com.orderflow.order.repository;

import com.orderflow.order.domain.IncidentAction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface IncidentActionRepository extends JpaRepository<IncidentAction, UUID> {

    List<IncidentAction> findByIncidentIdOrderByCreatedAtAsc(UUID incidentId);
}
