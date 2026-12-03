package com.orderflow.inventory.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.inventory.domain.AdjustmentOperationType;
import com.orderflow.inventory.domain.InventoryAdjustment;
import com.orderflow.inventory.domain.InventoryStock;
import com.orderflow.inventory.domain.MovementType;
import com.orderflow.inventory.domain.Product;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.domain.StockMovement;
import com.orderflow.inventory.domain.Warehouse;
import com.orderflow.inventory.domain.WarehouseStatus;
import com.orderflow.inventory.dto.InventoryDtos.ActorContext;
import com.orderflow.inventory.dto.InventoryDtos.AdjustStockRequest;
import com.orderflow.inventory.dto.InventoryDtos.InventoryStockResponse;
import com.orderflow.inventory.dto.InventoryDtos.InventorySummaryResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReceiveStockRequest;
import com.orderflow.inventory.dto.InventoryDtos.StockMovementResponse;
import com.orderflow.inventory.dto.InventoryDtos.StockTransferResponse;
import com.orderflow.inventory.dto.InventoryDtos.TransferStockRequest;
import com.orderflow.inventory.repository.InventoryAdjustmentRepository;
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.ProductRepository;
import com.orderflow.inventory.repository.StockMovementRepository;
import com.orderflow.inventory.repository.StockReservationRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import org.slf4j.MDC;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class StockOperationService {

    private static final Set<String> STOCK_SORT_FIELDS = Set.of("onHandQuantity", "reservedQuantity", "availableQuantity", "updatedAt");
    private static final Set<String> MOVEMENT_SORT_FIELDS = Set.of("createdAt", "quantityDelta", "movementType");

    private final ProductRepository productRepository;
    private final WarehouseRepository warehouseRepository;
    private final InventoryStockRepository stockRepository;
    private final StockMovementRepository movementRepository;
    private final InventoryAdjustmentRepository adjustmentRepository;
    private final StockReservationRepository reservationRepository;
    private final InventoryStockInitializer stockInitializer;
    private final InventoryCacheService cacheService;

    public StockOperationService(
            ProductRepository productRepository,
            WarehouseRepository warehouseRepository,
            InventoryStockRepository stockRepository,
            StockMovementRepository movementRepository,
            InventoryAdjustmentRepository adjustmentRepository,
            StockReservationRepository reservationRepository,
            InventoryStockInitializer stockInitializer,
            InventoryCacheService cacheService
    ) {
        this.productRepository = productRepository;
        this.warehouseRepository = warehouseRepository;
        this.stockRepository = stockRepository;
        this.movementRepository = movementRepository;
        this.adjustmentRepository = adjustmentRepository;
        this.reservationRepository = reservationRepository;
        this.stockInitializer = stockInitializer;
        this.cacheService = cacheService;
    }

    @Transactional
    public InventoryStockResponse receiveStock(ReceiveStockRequest request, ActorContext actor) {
        Optional<InventoryStockResponse> replay = checkAdjustmentIdempotency(
                request.idempotencyKey(),
                AdjustmentOperationType.RECEIVE,
                request.productId(),
                request.warehouseId(),
                null,
                request.quantity()
        );
        if (replay.isPresent()) {
            return replay.get();
        }

        Product product = requireActiveProduct(request.productId());
        Warehouse warehouse = warehouseRepository.findByIdForUpdate(request.warehouseId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found"));
        if (warehouse.getStatus() != WarehouseStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot receive stock into non-active warehouse " + warehouse.getCode());
        }

        stockInitializer.ensureRowExists(product.getId(), warehouse.getId());
        InventoryStock stock = stockRepository.findByProductIdAndWarehouseIdForUpdate(product.getId(), warehouse.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR, "Failed to lock inventory stock row"));

        validateWarehouseCapacity(warehouse, request.quantity());
        int previousOnHand = stock.getOnHandQuantity();
        stock.receive(request.quantity());
        InventoryStock saved = stockRepository.save(stock);

        recordAdjustmentAndMovement(
                request.idempotencyKey(),
                AdjustmentOperationType.RECEIVE,
                MovementType.RECEIVE,
                saved,
                null,
                request.quantity(),
                previousOnHand,
                request.reason(),
                request.referenceCode(),
                actor
        );
        cacheService.evictStockAfterCommit();
        return InventoryMappers.toStock(saved);
    }

    @Transactional
    public InventoryStockResponse adjustStock(AdjustStockRequest request, ActorContext actor) {
        int delta = request.quantityDelta();
        if (delta == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Adjustment quantityDelta must be non-zero");
        }
        Optional<InventoryStockResponse> replay = checkAdjustmentIdempotency(
                request.idempotencyKey(),
                AdjustmentOperationType.ADJUSTMENT,
                request.productId(),
                request.warehouseId(),
                null,
                delta
        );
        if (replay.isPresent()) {
            return replay.get();
        }

        Product product = requireActiveProduct(request.productId());
        Warehouse warehouse = warehouseRepository.findByIdForUpdate(request.warehouseId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found"));
        if (warehouse.getStatus() == WarehouseStatus.INACTIVE) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot adjust stock in inactive warehouse " + warehouse.getCode());
        }

        if (delta > 0) {
            stockInitializer.ensureRowExists(product.getId(), warehouse.getId());
        }
        InventoryStock stock = stockRepository.findByProductIdAndWarehouseIdForUpdate(product.getId(), warehouse.getId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.CONFLICT,
                        "Cannot apply negative stock adjustment when no stock balance exists"
                ));

        if (delta > 0) {
            validateWarehouseCapacity(warehouse, delta);
        }
        int previousOnHand = stock.getOnHandQuantity();
        stock.adjust(delta);
        InventoryStock saved = stockRepository.save(stock);

        MovementType movementType = delta > 0 ? MovementType.ADJUSTMENT_IN : MovementType.ADJUSTMENT_OUT;
        recordAdjustmentAndMovement(
                request.idempotencyKey(),
                AdjustmentOperationType.ADJUSTMENT,
                movementType,
                saved,
                null,
                delta,
                previousOnHand,
                request.reason(),
                request.referenceCode(),
                actor
        );
        cacheService.evictStockAfterCommit();
        return InventoryMappers.toStock(saved);
    }

    @Transactional
    public StockTransferResponse transferStock(TransferStockRequest request, ActorContext actor) {
        if (request.sourceWarehouseId().equals(request.targetWarehouseId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Source and target warehouses must differ");
        }

        if (request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
            String key = request.idempotencyKey().trim();
            Optional<InventoryAdjustment> existingOpt = adjustmentRepository.findByIdempotencyKey(key);
            if (existingOpt.isPresent()) {
                InventoryAdjustment adj = existingOpt.get();
                if (adj.getOperationType() != AdjustmentOperationType.TRANSFER
                        || !adj.getProduct().getId().equals(request.productId())
                        || !adj.getWarehouse().getId().equals(request.sourceWarehouseId())
                        || adj.getTargetWarehouse() == null
                        || !adj.getTargetWarehouse().getId().equals(request.targetWarehouseId())
                        || adj.getQuantityChange() != request.quantity()) {
                    throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different transfer payload");
                }
                InventoryStock src = stockRepository.findByProductIdAndWarehouseId(request.productId(), request.sourceWarehouseId())
                        .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Source stock not found"));
                InventoryStock tgt = stockRepository.findByProductIdAndWarehouseId(request.productId(), request.targetWarehouseId())
                        .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Target stock not found"));
                return new StockTransferResponse(
                        InventoryMappers.toStock(src),
                        InventoryMappers.toStock(tgt),
                        AdjustmentOperationType.TRANSFER,
                        request.quantity(),
                        adj.getReferenceCode(),
                        adj.getCreatedAt()
                );
            }
        }

        Product product = requireActiveProduct(request.productId());
        // Always acquire warehouse and stock locks in deterministic UUID order to prevent deadlocks
        boolean sourceFirst = request.sourceWarehouseId().compareTo(request.targetWarehouseId()) <= 0;
        UUID firstWhId = sourceFirst ? request.sourceWarehouseId() : request.targetWarehouseId();
        UUID secondWhId = sourceFirst ? request.targetWarehouseId() : request.sourceWarehouseId();

        Warehouse firstWh = warehouseRepository.findByIdForUpdate(firstWhId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found: " + firstWhId));
        Warehouse secondWh = warehouseRepository.findByIdForUpdate(secondWhId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found: " + secondWhId));

        Warehouse sourceWarehouse = sourceFirst ? firstWh : secondWh;
        Warehouse targetWarehouse = sourceFirst ? secondWh : firstWh;

        if (sourceWarehouse.getStatus() == WarehouseStatus.INACTIVE) {
            throw new BusinessException(ErrorCode.CONFLICT, "Source warehouse is inactive: " + sourceWarehouse.getCode());
        }
        if (targetWarehouse.getStatus() != WarehouseStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.CONFLICT, "Target warehouse is not active: " + targetWarehouse.getCode());
        }

        stockInitializer.ensureRowExists(product.getId(), targetWarehouse.getId());

        InventoryStock firstStock = stockRepository.findByProductIdAndWarehouseIdForUpdate(product.getId(), firstWhId)
                .orElse(null);
        InventoryStock secondStock = stockRepository.findByProductIdAndWarehouseIdForUpdate(product.getId(), secondWhId)
                .orElse(null);

        InventoryStock sourceStock = sourceFirst ? firstStock : secondStock;
        InventoryStock targetStock = sourceFirst ? secondStock : firstStock;

        if (sourceStock == null) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK, "No stock balance exists in source warehouse " + sourceWarehouse.getCode());
        }
        if (targetStock == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Failed to lock target warehouse stock row");
        }

        validateWarehouseCapacity(targetWarehouse, request.quantity());
        int previousSourceOnHand = sourceStock.getOnHandQuantity();
        sourceStock.transferOut(request.quantity());
        targetStock.receive(request.quantity());

        InventoryStock savedSource = stockRepository.save(sourceStock);
        InventoryStock savedTarget = stockRepository.save(targetStock);

        String ref = request.referenceCode() != null && !request.referenceCode().isBlank()
                ? request.referenceCode().trim()
                : "TRF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String corrId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);

        adjustmentRepository.save(new InventoryAdjustment(
                request.idempotencyKey(),
                AdjustmentOperationType.TRANSFER,
                product,
                sourceWarehouse,
                targetWarehouse,
                request.quantity(),
                previousSourceOnHand,
                savedSource.getOnHandQuantity(),
                request.reason(),
                ref,
                actor.userId(),
                actor.email()
        ));

        movementRepository.save(new StockMovement(
                MovementType.TRANSFER_OUT,
                savedSource,
                targetWarehouse,
                null,
                -request.quantity(),
                ref,
                request.reason(),
                actor.userId(),
                actor.email(),
                corrId
        ));
        movementRepository.save(new StockMovement(
                MovementType.TRANSFER_IN,
                savedTarget,
                sourceWarehouse,
                null,
                request.quantity(),
                ref,
                request.reason(),
                actor.userId(),
                actor.email(),
                corrId
        ));

        cacheService.evictStockAfterCommit();
        return new StockTransferResponse(
                InventoryMappers.toStock(savedSource),
                InventoryMappers.toStock(savedTarget),
                AdjustmentOperationType.TRANSFER,
                request.quantity(),
                ref,
                Instant.now()
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<InventoryStockResponse> listStock(
            UUID productId,
            UUID warehouseId,
            String search,
            boolean lowStockOnly,
            boolean outOfStockOnly,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        String ver = cacheService.currentStockVersion();
        String cacheKey = "stock:v" + ver + ":" + InventoryMappers.sha256Hex(
                productId + "|" + warehouseId + "|" + search + "|" + lowStockOnly + "|" + outOfStockOnly
                        + "|" + page + "|" + size + "|" + sortBy + "|" + sortDir
        ).substring(0, 16);

        Optional<PageResponse<InventoryStockResponse>> cached = cacheService.get(cacheKey, new TypeReference<>() {});
        if (cached.isPresent()) {
            return cached.get();
        }

        Pageable pageable = InventoryMappers.buildPageable(page, size, sortBy, sortDir, STOCK_SORT_FIELDS, "availableQuantity");
        PageResponse<InventoryStockResponse> result = InventoryMappers.toPage(
                stockRepository.search(
                        productId,
                        warehouseId,
                        InventoryMappers.normalizeLikePattern(search),
                        lowStockOnly,
                        outOfStockOnly,
                        pageable
                ),
                InventoryMappers::toStock
        );
        cacheService.put(cacheKey, result, cacheService.getStockTtlSeconds());
        return result;
    }

    @Transactional(readOnly = true)
    public PageResponse<InventoryStockResponse> listLowStockReport(UUID warehouseId, int page, int size) {
        return listStock(null, warehouseId, null, true, false, page, size, "availableQuantity", "asc");
    }

    @Transactional(readOnly = true)
    public PageResponse<StockMovementResponse> listMovements(
            UUID productId,
            UUID warehouseId,
            MovementType movementType,
            String search,
            int page,
            int size,
            String sortDir
    ) {
        Pageable pageable = InventoryMappers.buildPageable(page, size, "createdAt", sortDir, MOVEMENT_SORT_FIELDS, "createdAt");
        return InventoryMappers.toPage(
                movementRepository.search(
                        productId,
                        warehouseId,
                        movementType,
                        InventoryMappers.normalizeLikePattern(search),
                        pageable
                ),
                InventoryMappers::toMovement
        );
    }

    @Transactional(readOnly = true)
    public InventorySummaryResponse getSummary() {
        String ver = cacheService.currentStockVersion();
        String cacheKey = "summary:v" + ver;
        Optional<InventorySummaryResponse> cached = cacheService.get(cacheKey, new TypeReference<>() {});
        if (cached.isPresent()) {
            return cached.get();
        }

        long activeProducts = productRepository.countByActiveTrue();
        long totalProducts = productRepository.count();
        long activeWarehouses = warehouseRepository.countByStatus(WarehouseStatus.ACTIVE);
        long totalWarehouses = warehouseRepository.count();

        List<Object[]> sums = stockRepository.summarizeGlobalQuantities();
        long onHand = 0L;
        long reserved = 0L;
        long available = 0L;
        if (!sums.isEmpty() && sums.get(0) != null) {
            Object[] row = sums.get(0);
            onHand = row[0] != null ? ((Number) row[0]).longValue() : 0L;
            reserved = row[1] != null ? ((Number) row[1]).longValue() : 0L;
            available = row[2] != null ? ((Number) row[2]).longValue() : 0L;
        }

        long lowStockProducts = productRepository.countActiveLowStockProducts();
        long outOfStockProducts = productRepository.countActiveOutOfStockProducts();
        long activeReservations = reservationRepository.countByStatus(ReservationStatus.RESERVED);

        InventorySummaryResponse summary = new InventorySummaryResponse(
                activeProducts,
                totalProducts,
                activeWarehouses,
                totalWarehouses,
                onHand,
                reserved,
                available,
                lowStockProducts,
                outOfStockProducts,
                activeReservations
        );
        cacheService.put(cacheKey, summary, cacheService.getStockTtlSeconds());
        return summary;
    }

    private Optional<InventoryStockResponse> checkAdjustmentIdempotency(
            String idempotencyKey,
            AdjustmentOperationType expectedOp,
            UUID productId,
            UUID warehouseId,
            UUID targetWarehouseId,
            int quantityChange
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        Optional<InventoryAdjustment> existingOpt = adjustmentRepository.findByIdempotencyKey(idempotencyKey.trim());
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }
        InventoryAdjustment adj = existingOpt.get();
        boolean sameTarget = (targetWarehouseId == null && adj.getTargetWarehouse() == null)
                || (targetWarehouseId != null && adj.getTargetWarehouse() != null
                && targetWarehouseId.equals(adj.getTargetWarehouse().getId()));
        if (adj.getOperationType() != expectedOp
                || !adj.getProduct().getId().equals(productId)
                || !adj.getWarehouse().getId().equals(warehouseId)
                || !sameTarget
                || adj.getQuantityChange() != quantityChange) {
            throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different stock payload");
        }
        InventoryStock current = stockRepository.findByProductIdAndWarehouseId(productId, warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Inventory stock not found"));
        return Optional.of(InventoryMappers.toStock(current));
    }

    private Product requireActiveProduct(UUID productId) {
        Product product = productRepository.findWithCategoryById(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product not found"));
        if (!product.isActive()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Product is inactive: " + product.getSku());
        }
        return product;
    }

    private void validateWarehouseCapacity(Warehouse warehouse, int incomingUnits) {
        if (warehouse.getCapacityUnits() == null) {
            return;
        }
        long currentOnHand = stockRepository.sumOnHandByWarehouseId(warehouse.getId());
        if (currentOnHand + incomingUnits > warehouse.getCapacityUnits()) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Warehouse " + warehouse.getCode() + " capacity (" + warehouse.getCapacityUnits()
                            + ") exceeded (current=" + currentOnHand + ", incoming=" + incomingUnits + ")"
            );
        }
    }

    private void recordAdjustmentAndMovement(
            String idempotencyKey,
            AdjustmentOperationType operationType,
            MovementType movementType,
            InventoryStock savedStock,
            Warehouse relatedWarehouse,
            int quantityDelta,
            int previousOnHand,
            String reason,
            String referenceCode,
            ActorContext actor
    ) {
        String corrId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        adjustmentRepository.save(new InventoryAdjustment(
                idempotencyKey,
                operationType,
                savedStock.getProduct(),
                savedStock.getWarehouse(),
                relatedWarehouse,
                quantityDelta,
                previousOnHand,
                savedStock.getOnHandQuantity(),
                reason,
                referenceCode,
                actor.userId(),
                actor.email()
        ));
        movementRepository.save(new StockMovement(
                movementType,
                savedStock,
                relatedWarehouse,
                null,
                quantityDelta,
                referenceCode,
                reason,
                actor.userId(),
                actor.email(),
                corrId
        ));
    }
}
