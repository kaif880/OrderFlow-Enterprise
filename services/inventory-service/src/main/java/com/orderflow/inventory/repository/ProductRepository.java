package com.orderflow.inventory.repository;

import com.orderflow.inventory.domain.Product;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.lang.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    boolean existsBySkuIgnoreCase(String sku);

    boolean existsBySkuIgnoreCaseAndIdNot(String sku, UUID id);

    @EntityGraph(attributePaths = "category")
    Optional<Product> findWithCategoryById(UUID id);

    long countByActiveTrue();

    @Override
    @EntityGraph(attributePaths = "category")
    Page<Product> findAll(@Nullable Specification<Product> spec, Pageable pageable);

    default Page<Product> search(String search, UUID categoryId, Boolean active, Pageable pageable) {
        Specification<Product> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (categoryId != null) {
                predicates.add(cb.equal(root.get("category").get("id"), categoryId));
            }
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(SpecificationPredicates.likeAnyLower(
                        cb, search, root.get("sku"), root.get("name")));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }

    @Query("""
            SELECT COUNT(p) FROM Product p
            WHERE p.active = true
              AND (SELECT COALESCE(SUM(s.availableQuantity), 0) FROM InventoryStock s WHERE s.product.id = p.id) = 0
            """)
    long countActiveOutOfStockProducts();

    @Query("""
            SELECT COUNT(p) FROM Product p
            WHERE p.active = true
              AND (SELECT COALESCE(SUM(s.availableQuantity), 0) FROM InventoryStock s WHERE s.product.id = p.id) > 0
              AND (SELECT COALESCE(SUM(s.availableQuantity), 0) FROM InventoryStock s WHERE s.product.id = p.id) <= p.reorderThreshold
            """)
    long countActiveLowStockProducts();
}
