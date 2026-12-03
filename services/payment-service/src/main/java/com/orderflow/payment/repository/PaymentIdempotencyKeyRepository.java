package com.orderflow.payment.repository;

import com.orderflow.payment.domain.PaymentIdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PaymentIdempotencyKeyRepository extends JpaRepository<PaymentIdempotencyKey, UUID> {

    Optional<PaymentIdempotencyKey> findByIdempotencyKey(String idempotencyKey);
}
