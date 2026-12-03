package com.orderflow.order.repository;

import com.orderflow.order.domain.OrderItem;
import com.orderflow.order.domain.OrderItemReservationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderItemRepository extends JpaRepository<OrderItem, UUID> {

    List<OrderItem> findByOrderIdOrderByLineNumberAsc(UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM OrderItem i WHERE i.id = :id")
    Optional<OrderItem> findByIdForUpdate(@Param("id") UUID id);

    List<OrderItem> findByOrderIdAndReservationStatus(UUID orderId, OrderItemReservationStatus status);
}
