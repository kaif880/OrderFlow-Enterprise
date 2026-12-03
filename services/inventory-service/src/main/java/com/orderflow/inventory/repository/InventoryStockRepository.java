package com.orderflow.inventory.repository;

import com.orderflow.inventory.domain.InventoryStock;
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

public interface InventoryStockRepository
        extends JpaRepository<InventoryStock, UUID>, JpaSpecificationExecutor<InventoryStock> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT s FROM InventoryStock s
            JOIN FETCH s.product p
            JOIN FETCH s.warehouse w
            WHERE p.id = :productId AND w.id = :warehouseId
            """)
    Optional<InventoryStock> findByProductIdAndWarehouseIdForUpdate(
            @Param("productId") UUID productId,
            @Param("warehouseId") UUID warehouseId
    );

    @EntityGraph(attributePaths = {"product", "product.category", "warehouse"})
    Optional<InventoryStock> findByProductIdAndWarehouseId(UUID productId, UUID warehouseId);

    @Override
    @EntityGraph(attributePaths = {"product", "product.category", "warehouse"})
    Page<InventoryStock> findAll(@Nullable Specification<InventoryStock> spec, Pageable pageable);

    default Page<InventoryStock> search(
            UUID productId,
            UUID warehouseId,
            String search,
            boolean lowStockOnly,
            boolean outOfStockOnly,
            Pageable pageable
    ) {
        Specification<InventoryStock> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (productId != null) {
                predicates.add(cb.equal(root.get("product").get("id"), productId));
            }
            if (warehouseId != null) {
                predicates.add(cb.equal(root.get("warehouse").get("id"), warehouseId));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(SpecificationPredicates.likeAnyLower(
                        cb, search,
                        root.get("product").get("sku"),
                        root.get("product").get("name"),
                        root.get("warehouse").get("code"),
                        root.get("warehouse").get("name")));
            }
            if (lowStockOnly) {
                predicates.add(cb.lessThanOrEqualTo(
                        root.get("availableQuantity"), root.get("product").get("reorderThreshold")));
            }
            if (outOfStockOnly) {
                predicates.add(cb.equal(root.get("availableQuantity"), 0));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }

    @Query("SELECT COALESCE(SUM(s.onHandQuantity), 0) FROM InventoryStock s WHERE s.warehouse.id = :warehouseId")
    long sumOnHandByWarehouseId(@Param("warehouseId") UUID warehouseId);

    @Query("SELECT COALESCE(SUM(s.onHandQuantity), 0), COALESCE(SUM(s.reservedQuantity), 0), COALESCE(SUM(s.availableQuantity), 0) FROM InventoryStock s")
    List<Object[]> summarizeGlobalQuantities();
}
