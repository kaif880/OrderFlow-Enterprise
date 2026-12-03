package com.orderflow.inventory.repository;

import com.orderflow.inventory.domain.MovementType;
import com.orderflow.inventory.domain.StockMovement;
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

public interface StockMovementRepository
        extends JpaRepository<StockMovement, UUID>, JpaSpecificationExecutor<StockMovement> {

    @Override
    @EntityGraph(attributePaths = {"product", "warehouse", "relatedWarehouse"})
    Page<StockMovement> findAll(@Nullable Specification<StockMovement> spec, Pageable pageable);

    default Page<StockMovement> search(
            UUID productId,
            UUID warehouseId,
            MovementType movementType,
            String search,
            Pageable pageable
    ) {
        Specification<StockMovement> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (productId != null) {
                predicates.add(cb.equal(root.get("product").get("id"), productId));
            }
            if (warehouseId != null) {
                predicates.add(cb.equal(root.get("warehouse").get("id"), warehouseId));
            }
            if (movementType != null) {
                predicates.add(cb.equal(root.get("movementType"), movementType));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(SpecificationPredicates.likeAnyLower(
                        cb, search,
                        root.get("product").get("sku"),
                        root.get("warehouse").get("code"),
                        cb.coalesce(root.get("referenceCode"), ""),
                        cb.coalesce(root.get("actorEmail"), "")));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }
}
