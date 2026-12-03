package com.orderflow.payment.repository;

import com.orderflow.payment.domain.Refund;
import com.orderflow.payment.domain.RefundStatus;
import com.orderflow.payment.domain.RefundType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.lang.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefundRepository extends JpaRepository<Refund, UUID>, JpaSpecificationExecutor<Refund> {

    List<Refund> findByPaymentIdOrderByCreatedAtDesc(UUID paymentId);

    @EntityGraph(attributePaths = "payment")
    Optional<Refund> findWithPaymentById(UUID id);

    Optional<Refund> findByIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Refund r WHERE r.id = :id")
    Optional<Refund> findByIdForUpdate(@Param("id") UUID id);

    long countByStatus(RefundStatus status);

    @Override
    @EntityGraph(attributePaths = "payment")
    Page<Refund> findAll(@Nullable Specification<Refund> spec, Pageable pageable);

    default Page<Refund> search(
            UUID paymentId,
            UUID orderId,
            RefundStatus status,
            RefundType refundType,
            String search,
            Pageable pageable
    ) {
        Specification<Refund> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (paymentId != null) {
                predicates.add(cb.equal(root.get("payment").get("id"), paymentId));
            }
            if (orderId != null) {
                predicates.add(cb.equal(root.get("orderId"), orderId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (refundType != null) {
                predicates.add(cb.equal(root.get("refundType"), refundType));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(PaymentSpecificationPredicates.likeAnyLower(
                        cb, search,
                        root.get("refundNumber"),
                        root.get("providerRefundRef"),
                        root.get("reason"),
                        root.get("requestedByEmail"),
                        root.get("payment").get("paymentNumber"),
                        root.get("payment").get("orderNumber")
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }
}
