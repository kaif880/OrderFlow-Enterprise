package com.orderflow.order.repository;

import com.orderflow.order.domain.OrderIdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface OrderIdempotencyKeyRepository extends JpaRepository<OrderIdempotencyKey, UUID> {

    Optional<OrderIdempotencyKey> findByIdempotencyKey(String idempotencyKey);
}
