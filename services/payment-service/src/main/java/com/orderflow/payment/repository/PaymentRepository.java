package com.orderflow.payment.repository;

import com.orderflow.payment.domain.Payment;
import com.orderflow.payment.domain.PaymentOrderSyncStatus;
import com.orderflow.payment.domain.PaymentStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.lang.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID>, JpaSpecificationExecutor<Payment> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") UUID id);

    Optional<Payment> findFirstByOrderIdOrderByCreatedAtDesc(UUID orderId);

    Optional<Payment> findFirstByOrderIdAndStatusIn(UUID orderId, Collection<PaymentStatus> statuses);

    long countByStatus(PaymentStatus status);

    @Query("SELECT COALESCE(SUM(p.capturedAmount), 0) FROM Payment p WHERE p.status IN ('CAPTURED', 'PARTIALLY_REFUNDED', 'REFUNDED')")
    BigDecimal sumCapturedAmount();

    @Query("SELECT COALESCE(SUM(p.refundedAmount), 0) FROM Payment p")
    BigDecimal sumRefundedAmount();

    @Query("SELECT COALESCE(SUM(p.amount), 0) FROM Payment p WHERE p.status IN ('PENDING', 'AUTHORIZED')")
    BigDecimal sumPendingOrAuthorizedAmount();

    @Query("""
            SELECT p.id FROM Payment p
            WHERE (p.status = 'CAPTURED' AND p.orderSyncStatus IN ('CONFIRM_PENDING', 'SYNC_FAILED', 'LOCKED'))
               OR p.orderSyncStatus = 'COMPENSATION_PENDING'
            ORDER BY p.updatedAt ASC
            """)
    List<UUID> findOrderSyncPendingPaymentIds(Pageable pageable);

    @Override
    Page<Payment> findAll(@Nullable Specification<Payment> spec, Pageable pageable);

    default Page<Payment> search(
            PaymentStatus status,
            PaymentOrderSyncStatus syncStatus,
            UUID orderId,
            String search,
            boolean failedOnly,
            Pageable pageable
    ) {
        Specification<Payment> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            } else if (failedOnly) {
                predicates.add(cb.or(
                        cb.equal(root.get("status"), PaymentStatus.FAILED),
                        root.get("orderSyncStatus").in(
                                PaymentOrderSyncStatus.CONFIRM_PENDING,
                                PaymentOrderSyncStatus.COMPENSATION_PENDING,
                                PaymentOrderSyncStatus.SYNC_FAILED
                        )
                ));
            }
            if (syncStatus != null) {
                predicates.add(cb.equal(root.get("orderSyncStatus"), syncStatus));
            }
            if (orderId != null) {
                predicates.add(cb.equal(root.get("orderId"), orderId));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(PaymentSpecificationPredicates.likeAnyLower(
                        cb, search,
                        root.get("paymentNumber"),
                        root.get("orderNumber"),
                        root.get("customerCode"),
                        root.get("customerEmail"),
                        root.get("providerCaptureRef"),
                        root.get("providerAuthorizationRef")
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }
}
