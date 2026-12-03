package com.orderflow.inventory.repository;

import com.orderflow.inventory.domain.AdjustmentOperationType;
import com.orderflow.inventory.domain.InventoryAdjustment;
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
import java.util.Optional;
import java.util.UUID;

public interface InventoryAdjustmentRepository
        extends JpaRepository<InventoryAdjustment, UUID>, JpaSpecificationExecutor<InventoryAdjustment> {

    @EntityGraph(attributePaths = {"product", "warehouse", "targetWarehouse"})
    Optional<InventoryAdjustment> findByIdempotencyKey(String idempotencyKey);

    @Override
    @EntityGraph(attributePaths = {"product", "warehouse", "targetWarehouse"})
    Page<InventoryAdjustment> findAll(@Nullable Specification<InventoryAdjustment> spec, Pageable pageable);

    default Page<InventoryAdjustment> search(
            UUID productId,
            UUID warehouseId,
            AdjustmentOperationType operationType,
            Pageable pageable
    ) {
        Specification<InventoryAdjustment> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (productId != null) {
                predicates.add(cb.equal(root.get("product").get("id"), productId));
            }
            if (warehouseId != null) {
                predicates.add(cb.equal(root.get("warehouse").get("id"), warehouseId));
            }
            if (operationType != null) {
                predicates.add(cb.equal(root.get("operationType"), operationType));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }
}
