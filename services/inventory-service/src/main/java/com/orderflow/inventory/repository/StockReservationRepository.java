package com.orderflow.inventory.repository;

import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.domain.StockReservation;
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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StockReservationRepository
        extends JpaRepository<StockReservation, UUID>, JpaSpecificationExecutor<StockReservation> {

    @EntityGraph(attributePaths = {"product", "warehouse"})
    Optional<StockReservation> findWithDetailsById(UUID id);

    @EntityGraph(attributePaths = {"product", "warehouse"})
    Optional<StockReservation> findByIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM StockReservation r
            JOIN FETCH r.product
            JOIN FETCH r.warehouse
            WHERE r.id = :id
            """)
    Optional<StockReservation> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT r.id FROM StockReservation r
            WHERE r.status = 'RESERVED' AND r.expiresAt <= :now
            ORDER BY r.expiresAt ASC
            """)
    List<UUID> findDueReservationIds(@Param("now") Instant now, Pageable pageable);

    boolean existsByWarehouseIdAndStatus(UUID warehouseId, ReservationStatus status);

    long countByStatus(ReservationStatus status);

    @Override
    @EntityGraph(attributePaths = {"product", "warehouse"})
    Page<StockReservation> findAll(@Nullable Specification<StockReservation> spec, Pageable pageable);

    default Page<StockReservation> search(
            ReservationStatus status,
            UUID productId,
            UUID warehouseId,
            String search,
            Pageable pageable
    ) {
        Specification<StockReservation> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (productId != null) {
                predicates.add(cb.equal(root.get("product").get("id"), productId));
            }
            if (warehouseId != null) {
                predicates.add(cb.equal(root.get("warehouse").get("id"), warehouseId));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(SpecificationPredicates.likeAnyLower(
                        cb, search,
                        root.get("idempotencyKey"),
                        cb.coalesce(root.get("orderReference"), ""),
                        root.get("product").get("sku"),
                        root.get("warehouse").get("code")));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }
}
