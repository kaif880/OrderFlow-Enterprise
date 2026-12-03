package com.orderflow.inventory.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.inventory.domain.Product;
import com.orderflow.inventory.domain.ProductCategory;
import com.orderflow.inventory.dto.InventoryDtos.CategoryResponse;
import com.orderflow.inventory.dto.InventoryDtos.ProductResponse;
import com.orderflow.inventory.dto.InventoryDtos.UpsertCategoryRequest;
import com.orderflow.inventory.dto.InventoryDtos.UpsertProductRequest;
import com.orderflow.inventory.repository.ProductCategoryRepository;
import com.orderflow.inventory.repository.ProductRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class CatalogService {

    private static final Set<String> CATEGORY_SORT_FIELDS = Set.of("code", "name", "createdAt", "updatedAt");
    private static final Set<String> PRODUCT_SORT_FIELDS = Set.of("sku", "name", "unitPrice", "reorderThreshold", "createdAt", "updatedAt");

    private final ProductCategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final InventoryCacheService cacheService;

    public CatalogService(
            ProductCategoryRepository categoryRepository,
            ProductRepository productRepository,
            InventoryCacheService cacheService
    ) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.cacheService = cacheService;
    }

    @Transactional(readOnly = true)
    public PageResponse<CategoryResponse> listCategories(
            String search,
            Boolean active,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        String version = cacheService.currentCatalogVersion();
        String cacheKey = "categories:v" + version + ":" + safeHash(search + "|" + active + "|" + page + "|" + size + "|" + sortBy + "|" + sortDir);
        Optional<PageResponse<CategoryResponse>> cached = cacheService.get(cacheKey, new TypeReference<>() {});
        if (cached.isPresent()) {
            return cached.get();
        }

        Pageable pageable = InventoryMappers.buildPageable(page, size, sortBy, sortDir, CATEGORY_SORT_FIELDS, "name");
        PageResponse<CategoryResponse> result = InventoryMappers.toPage(
                categoryRepository.search(InventoryMappers.normalizeLikePattern(search), active, pageable),
                InventoryMappers::toCategory
        );
        cacheService.put(cacheKey, result, cacheService.getCatalogTtlSeconds());
        return result;
    }

    @Transactional
    public CategoryResponse createCategory(UpsertCategoryRequest request) {
        String code = request.code().trim();
        String name = request.name().trim();
        if (categoryRepository.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Category code already exists: " + code);
        }
        if (categoryRepository.existsByNameIgnoreCase(name)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Category name already exists: " + name);
        }
        boolean active = request.active() == null || request.active();
        ProductCategory saved = categoryRepository.save(
                new ProductCategory(code, name, request.description(), active));
        cacheService.evictCatalogAndStockAfterCommit();
        return InventoryMappers.toCategory(saved);
    }

    @Transactional
    public CategoryResponse updateCategory(UUID categoryId, UpsertCategoryRequest request) {
        ProductCategory existing = categoryRepository.findById(categoryId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product category not found"));
        String code = request.code().trim();
        String name = request.name().trim();
        if (categoryRepository.existsByCodeIgnoreCaseAndIdNot(code, categoryId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Category code already exists: " + code);
        }
        if (categoryRepository.existsByNameIgnoreCaseAndIdNot(name, categoryId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Category name already exists: " + name);
        }
        boolean active = request.active() != null ? request.active() : existing.isActive();
        existing.update(code, name, request.description(), active);
        ProductCategory saved = categoryRepository.save(existing);
        cacheService.evictCatalogAndStockAfterCommit();
        return InventoryMappers.toCategory(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<ProductResponse> listProducts(
            String search,
            UUID categoryId,
            Boolean active,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        String version = cacheService.currentCatalogVersion();
        String cacheKey = "products:v" + version + ":" + safeHash(search + "|" + categoryId + "|" + active + "|" + page + "|" + size + "|" + sortBy + "|" + sortDir);
        Optional<PageResponse<ProductResponse>> cached = cacheService.get(cacheKey, new TypeReference<>() {});
        if (cached.isPresent()) {
            return cached.get();
        }

        Pageable pageable = InventoryMappers.buildPageable(page, size, sortBy, sortDir, PRODUCT_SORT_FIELDS, "createdAt");
        PageResponse<ProductResponse> result = InventoryMappers.toPage(
                productRepository.search(InventoryMappers.normalizeLikePattern(search), categoryId, active, pageable),
                InventoryMappers::toProduct
        );
        cacheService.put(cacheKey, result, cacheService.getCatalogTtlSeconds());
        return result;
    }

    @Transactional(readOnly = true)
    public ProductResponse getProduct(UUID productId) {
        String version = cacheService.currentCatalogVersion();
        String cacheKey = "product:v" + version + ":" + productId;
        Optional<ProductResponse> cached = cacheService.get(cacheKey, new TypeReference<>() {});
        if (cached.isPresent()) {
            return cached.get();
        }

        Product product = productRepository.findWithCategoryById(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product not found"));
        ProductResponse response = InventoryMappers.toProduct(product);
        cacheService.put(cacheKey, response, cacheService.getCatalogTtlSeconds());
        return response;
    }

    @Transactional
    public ProductResponse createProduct(UpsertProductRequest request) {
        String sku = request.sku().trim();
        if (productRepository.existsBySkuIgnoreCase(sku)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Product SKU already exists: " + sku);
        }
        ProductCategory category = categoryRepository.findById(request.categoryId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product category not found"));

        int threshold = request.reorderThreshold() != null ? request.reorderThreshold() : 10;
        boolean active = request.active() == null || request.active();
        Product saved = productRepository.save(new Product(
                sku,
                request.name(),
                request.description(),
                category,
                request.unitPrice(),
                request.currency(),
                threshold,
                active
        ));
        cacheService.evictCatalogAndStockAfterCommit();
        return InventoryMappers.toProduct(saved);
    }

    @Transactional
    public ProductResponse updateProduct(UUID productId, UpsertProductRequest request) {
        Product existing = productRepository.findWithCategoryById(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product not found"));
        String sku = request.sku().trim();
        if (productRepository.existsBySkuIgnoreCaseAndIdNot(sku, productId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Product SKU already exists: " + sku);
        }
        ProductCategory category = categoryRepository.findById(request.categoryId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product category not found"));

        int threshold = request.reorderThreshold() != null ? request.reorderThreshold() : existing.getReorderThreshold();
        boolean active = request.active() != null ? request.active() : existing.isActive();
        existing.updateDetails(
                sku,
                request.name(),
                request.description(),
                category,
                request.unitPrice(),
                request.currency(),
                threshold,
                active
        );
        Product saved = productRepository.save(existing);
        cacheService.evictCatalogAndStockAfterCommit();
        return InventoryMappers.toProduct(saved);
    }

    @Transactional
    public ProductResponse setProductActive(UUID productId, boolean active) {
        Product existing = productRepository.findWithCategoryById(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product not found"));
        existing.setActive(active);
        Product saved = productRepository.save(existing);
        cacheService.evictCatalogAndStockAfterCommit();
        return InventoryMappers.toProduct(saved);
    }

    private String safeHash(String raw) {
        return InventoryMappers.sha256Hex(raw).substring(0, 16);
    }
}
