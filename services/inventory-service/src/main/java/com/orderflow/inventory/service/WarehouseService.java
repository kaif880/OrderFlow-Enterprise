package com.orderflow.inventory.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.domain.Warehouse;
import com.orderflow.inventory.domain.WarehouseStatus;
import com.orderflow.inventory.dto.InventoryDtos.InventoryStockResponse;
import com.orderflow.inventory.dto.InventoryDtos.UpsertWarehouseRequest;
import com.orderflow.inventory.dto.InventoryDtos.WarehouseResponse;
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.StockReservationRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Service
public class WarehouseService {

    private static final Set<String> WAREHOUSE_SORT_FIELDS = Set.of("code", "name", "region", "city", "status", "createdAt", "updatedAt");
    private static final Set<String> STOCK_SORT_FIELDS = Set.of("onHandQuantity", "reservedQuantity", "availableQuantity", "updatedAt");

    private final WarehouseRepository warehouseRepository;
    private final InventoryStockRepository stockRepository;
    private final StockReservationRepository reservationRepository;
    private final InventoryCacheService cacheService;

    public WarehouseService(
            WarehouseRepository warehouseRepository,
            InventoryStockRepository stockRepository,
            StockReservationRepository reservationRepository,
            InventoryCacheService cacheService
    ) {
        this.warehouseRepository = warehouseRepository;
        this.stockRepository = stockRepository;
        this.reservationRepository = reservationRepository;
        this.cacheService = cacheService;
    }

    @Transactional(readOnly = true)
    public PageResponse<WarehouseResponse> listWarehouses(
            String search,
            WarehouseStatus status,
            String region,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        Pageable pageable = InventoryMappers.buildPageable(page, size, sortBy, sortDir, WAREHOUSE_SORT_FIELDS, "code");
        String normalizedRegion = region != null && !region.isBlank() ? region.trim() : null;
        return InventoryMappers.toPage(
                warehouseRepository.search(InventoryMappers.normalizeLikePattern(search), status, normalizedRegion, pageable),
                w -> InventoryMappers.toWarehouse(
                        w,
                        stockRepository.sumOnHandByWarehouseId(w.getId()),
                        countWarehouseActiveReservations(w.getId())
                )
        );
    }

    @Transactional(readOnly = true)
    public WarehouseResponse getWarehouse(UUID warehouseId) {
        Warehouse warehouse = warehouseRepository.findById(warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found"));
        return InventoryMappers.toWarehouse(
                warehouse,
                stockRepository.sumOnHandByWarehouseId(warehouse.getId()),
                countWarehouseActiveReservations(warehouse.getId())
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<InventoryStockResponse> getWarehouseInventory(
            UUID warehouseId,
            String search,
            boolean lowStockOnly,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        if (!warehouseRepository.existsById(warehouseId)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found");
        }
        Pageable pageable = InventoryMappers.buildPageable(page, size, sortBy, sortDir, STOCK_SORT_FIELDS, "availableQuantity");
        return InventoryMappers.toPage(
                stockRepository.search(null, warehouseId, InventoryMappers.normalizeLikePattern(search), lowStockOnly, false, pageable),
                InventoryMappers::toStock
        );
    }

    @Transactional
    public WarehouseResponse createWarehouse(UpsertWarehouseRequest request) {
        String code = request.code().trim();
        if (warehouseRepository.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Warehouse code already exists: " + code);
        }
        Warehouse saved = warehouseRepository.save(new Warehouse(
                code,
                request.name(),
                request.region(),
                request.city(),
                request.country(),
                request.address(),
                request.status() != null ? request.status() : WarehouseStatus.ACTIVE,
                request.capacityUnits()
        ));
        cacheService.evictStockAfterCommit();
        return InventoryMappers.toWarehouse(saved, 0L, 0L);
    }

    @Transactional
    public WarehouseResponse updateWarehouse(UUID warehouseId, UpsertWarehouseRequest request) {
        Warehouse existing = warehouseRepository.findByIdForUpdate(warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found"));

        String code = request.code().trim();
        if (warehouseRepository.existsByCodeIgnoreCaseAndIdNot(code, warehouseId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Warehouse code already exists: " + code);
        }

        WarehouseStatus targetStatus = request.status() != null ? request.status() : existing.getStatus();
        validateStatusTransition(warehouseId, targetStatus);

        long currentOnHand = stockRepository.sumOnHandByWarehouseId(warehouseId);
        if (request.capacityUnits() != null && request.capacityUnits() < currentOnHand) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Warehouse capacity (" + request.capacityUnits() + ") cannot be below current on-hand units (" + currentOnHand + ")"
            );
        }

        existing.updateDetails(
                code,
                request.name(),
                request.region(),
                request.city(),
                request.country(),
                request.address(),
                targetStatus,
                request.capacityUnits()
        );
        Warehouse saved = warehouseRepository.save(existing);
        cacheService.evictStockAfterCommit();
        return InventoryMappers.toWarehouse(saved, currentOnHand, countWarehouseActiveReservations(warehouseId));
    }

    @Transactional
    public WarehouseResponse updateWarehouseStatus(UUID warehouseId, WarehouseStatus targetStatus) {
        Warehouse existing = warehouseRepository.findByIdForUpdate(warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found"));
        validateStatusTransition(warehouseId, targetStatus);
        existing.setStatus(targetStatus);
        Warehouse saved = warehouseRepository.save(existing);
        cacheService.evictStockAfterCommit();
        return InventoryMappers.toWarehouse(
                saved,
                stockRepository.sumOnHandByWarehouseId(warehouseId),
                countWarehouseActiveReservations(warehouseId)
        );
    }

    private void validateStatusTransition(UUID warehouseId, WarehouseStatus targetStatus) {
        if (targetStatus == WarehouseStatus.INACTIVE
                && reservationRepository.existsByWarehouseIdAndStatus(warehouseId, ReservationStatus.RESERVED)) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Cannot deactivate warehouse while active RESERVED stock reservations exist"
            );
        }
    }

    private long countWarehouseActiveReservations(UUID warehouseId) {
        return reservationRepository.search(ReservationStatus.RESERVED, null, warehouseId, null, Pageable.ofSize(1))
                .getTotalElements();
    }
}
