package com.orderflow.payment.repository;

import com.orderflow.payment.domain.PaymentTransaction;
import com.orderflow.payment.domain.PaymentTransactionStatus;
import com.orderflow.payment.domain.PaymentTransactionType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.lang.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, UUID>, JpaSpecificationExecutor<PaymentTransaction> {

    List<PaymentTransaction> findByPaymentIdOrderByOccurredAtDesc(UUID paymentId);

    @Override
    @EntityGraph(attributePaths = "payment")
    Page<PaymentTransaction> findAll(@Nullable Specification<PaymentTransaction> spec, Pageable pageable);

    default Page<PaymentTransaction> search(
            UUID paymentId,
            UUID orderId,
            PaymentTransactionType transactionType,
            PaymentTransactionStatus status,
            String search,
            Pageable pageable
    ) {
        Specification<PaymentTransaction> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (paymentId != null) {
                predicates.add(cb.equal(root.get("payment").get("id"), paymentId));
            }
            if (orderId != null) {
                predicates.add(cb.equal(root.get("orderId"), orderId));
            }
            if (transactionType != null) {
                predicates.add(cb.equal(root.get("transactionType"), transactionType));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(PaymentSpecificationPredicates.likeAnyLower(
                        cb, search,
                        root.get("transactionReference"),
                        root.get("providerTransactionRef"),
                        root.get("actorEmail"),
                        root.get("payment").get("paymentNumber"),
                        root.get("payment").get("orderNumber")
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }
}
