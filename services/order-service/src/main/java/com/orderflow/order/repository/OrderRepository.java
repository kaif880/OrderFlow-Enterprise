package com.orderflow.order.repository;

import com.orderflow.order.domain.Order;
import com.orderflow.order.domain.OrderStatus;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID>, JpaSpecificationExecutor<Order> {

    @EntityGraph(attributePaths = "customer")
    Optional<Order> findWithCustomerById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o JOIN FETCH o.customer WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    long countByStatus(OrderStatus status);

    @Query("SELECT COALESCE(SUM(o.totalAmount), 0) FROM Order o WHERE o.status = :status")
    BigDecimal sumTotalAmountByStatus(@Param("status") OrderStatus status);

    @Query("""
            SELECT o.id FROM Order o
            WHERE o.status IN ('INVENTORY_RESERVED', 'AWAITING_PAYMENT', 'INVENTORY_PENDING', 'PAYMENT_AUTHORIZED', 'PAYMENT_FAILED')
              AND o.reservationExpiresAt IS NOT NULL
              AND o.reservationExpiresAt <= :now
            ORDER BY o.reservationExpiresAt ASC
            """)
    List<UUID> findDueExpiredOrderIds(@Param("now") Instant now, Pageable pageable);

    @Query("""
            SELECT o.id FROM Order o
            WHERE o.status IN ('INVENTORY_PENDING', 'CANCELLATION_PENDING', 'PAYMENT_CONFIRMING_INVENTORY', 'COMPENSATION_REQUIRED', 'PAYMENT_PENDING')
            ORDER BY o.updatedAt ASC
            """)
    List<UUID> findInFlightOrderIds(Pageable pageable);

    @Override
    @EntityGraph(attributePaths = "customer")
    Page<Order> findAll(@Nullable Specification<Order> spec, Pageable pageable);

    default Page<Order> search(
            OrderStatus status,
            UUID customerId,
            UUID warehouseId,
            String search,
            boolean failedOnly,
            Pageable pageable
    ) {
        Specification<Order> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            } else if (failedOnly) {
                predicates.add(root.get("status").in(
                        OrderStatus.INVENTORY_FAILED,
                        OrderStatus.PAYMENT_FAILED,
                        OrderStatus.CANCELLATION_PENDING,
                        OrderStatus.PAYMENT_CONFIRMING_INVENTORY,
                        OrderStatus.COMPENSATION_REQUIRED
                ));
            }
            if (customerId != null) {
                predicates.add(cb.equal(root.get("customer").get("id"), customerId));
            }
            if (warehouseId != null) {
                predicates.add(cb.equal(root.get("warehouseId"), warehouseId));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(OrderSpecificationPredicates.likeAnyLower(
                        cb, search,
                        root.get("orderNumber"),
                        root.get("warehouseCode"),
                        root.get("customer").get("fullName"),
                        root.get("customer").get("email"),
                        root.get("customer").get("customerCode")
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }
}
