package com.orderflow.inventory.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.inventory.config.InventoryProperties;
import com.orderflow.inventory.domain.InventoryStock;
import com.orderflow.inventory.domain.MovementType;
import com.orderflow.inventory.domain.Product;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.domain.StockMovement;
import com.orderflow.inventory.domain.StockReservation;
import com.orderflow.inventory.domain.Warehouse;
import com.orderflow.inventory.domain.WarehouseStatus;
import com.orderflow.inventory.dto.InventoryDtos.ActorContext;
import com.orderflow.inventory.dto.InventoryDtos.ExpirationSweepResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReservationResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReserveStockRequest;
import com.orderflow.inventory.port.InventoryReservationPort;
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.ProductRepository;
import com.orderflow.inventory.repository.StockMovementRepository;
import com.orderflow.inventory.repository.StockReservationRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class ReservationService implements InventoryReservationPort {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);
    private static final Set<String> RESERVATION_SORT_FIELDS = Set.of("createdAt", "expiresAt", "status", "quantity");

    private final ProductRepository productRepository;
    private final WarehouseRepository warehouseRepository;
    private final InventoryStockRepository stockRepository;
    private final StockReservationRepository reservationRepository;
    private final StockMovementRepository movementRepository;
    private final InventoryProperties inventoryProperties;
    private final InventoryCacheService cacheService;
    private final TransactionTemplate transactionTemplate;
    private final MeterRegistry metrics;

    public ReservationService(
            ProductRepository productRepository,
            WarehouseRepository warehouseRepository,
            InventoryStockRepository stockRepository,
            StockReservationRepository reservationRepository,
            StockMovementRepository movementRepository,
            InventoryProperties inventoryProperties,
            InventoryCacheService cacheService,
            PlatformTransactionManager transactionManager,
            ObjectProvider<MeterRegistry> registry
    ) {
        this.productRepository = productRepository;
        this.warehouseRepository = warehouseRepository;
        this.stockRepository = stockRepository;
        this.reservationRepository = reservationRepository;
        this.movementRepository = movementRepository;
        this.inventoryProperties = inventoryProperties;
        this.cacheService = cacheService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.metrics = registry.getIfAvailable();
    }

    @Override
    public ReservationResponse reserve(ReserveStockRequest request, ActorContext actor) {
        String idempotencyKey = request.idempotencyKey().trim();
        String requestHash = computeRequestHash(request);

        try {
            ReservationResponse response = transactionTemplate.execute(status ->
                    executeReserveTransaction(request, idempotencyKey, requestHash, actor));
            if (response == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Reservation transaction yielded no result");
            }
            return response;
        } catch (BusinessException ex) {
            if (ex.getErrorCode().getHttpStatus() < 500) {
                countRejection(ex.getErrorCode());
            }
            throw ex;
        } catch (DataIntegrityViolationException ex) {
            // Concurrent identical idempotencyKey insert collided on uk_stock_reservations_idempotency_key;
            // stock updates in the colliding tx rolled back cleanly, so inspect committed winner record.
            StockReservation winner = reservationRepository.findByIdempotencyKey(idempotencyKey)
                    .orElseThrow(() -> ex);
            if (!winner.getRequestHash().equals(requestHash)) {
                countRejection(ErrorCode.CONFLICT);
                throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different reservation payload");
            }
            return InventoryMappers.toReservation(winner);
        }
    }

    private void countRejection(ErrorCode reason) {
        if (metrics != null) {
            metrics.counter("orderflow.inventory.reservation.rejections", "reason", reason.name()).increment();
        }
    }

    protected ReservationResponse executeReserveTransaction(
            ReserveStockRequest request,
            String idempotencyKey,
            String requestHash,
            ActorContext actor
    ) {
        Optional<StockReservation> existingOpt = reservationRepository.findByIdempotencyKey(idempotencyKey);
        if (existingOpt.isPresent()) {
            StockReservation existing = existingOpt.get();
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different reservation payload");
            }
            return InventoryMappers.toReservation(existing);
        }

        Product product = productRepository.findWithCategoryById(request.productId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Product not found"));
        if (!product.isActive()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot reserve inactive product " + product.getSku());
        }

        Warehouse warehouse = warehouseRepository.findByIdForUpdate(request.warehouseId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Warehouse not found"));
        if (warehouse.getStatus() != WarehouseStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot reserve stock in warehouse with status " + warehouse.getStatus());
        }

        InventoryStock stock = stockRepository.findByProductIdAndWarehouseIdForUpdate(product.getId(), warehouse.getId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.INSUFFICIENT_STOCK,
                        "No stock available for product " + product.getSku() + " in warehouse " + warehouse.getCode()
                ));

        stock.reserve(request.quantity());
        InventoryStock savedStock = stockRepository.save(stock);

        int ttlMinutes = request.ttlMinutes() != null
                ? request.ttlMinutes()
                : inventoryProperties.getReservation().getDefaultTtlMinutes();
        ttlMinutes = Math.min(Math.max(1, ttlMinutes), inventoryProperties.getReservation().getMaxTtlMinutes());
        Instant expiresAt = Instant.now().plus(Duration.ofMinutes(ttlMinutes));

        StockReservation reservation = reservationRepository.saveAndFlush(new StockReservation(
                idempotencyKey,
                requestHash,
                request.orderReference(),
                product,
                warehouse,
                request.quantity(),
                expiresAt,
                actor.email() != null ? actor.email() : actor.userId()
        ));

        movementRepository.save(new StockMovement(
                MovementType.RESERVE,
                savedStock,
                null,
                reservation,
                -request.quantity(),
                request.orderReference(),
                "Stock reserved [key=" + idempotencyKey + "]",
                actor.userId(),
                actor.email(),
                MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
        ));

        cacheService.evictStockAfterCommit();
        return InventoryMappers.toReservation(reservation);
    }

    @Override
    @Transactional(noRollbackFor = BusinessException.class)
    public ReservationResponse confirm(UUID reservationId, String reason, ActorContext actor) {
        StockReservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Reservation not found"));

        if (reservation.getStatus() != ReservationStatus.RESERVED) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Reservation " + reservationId + " cannot be confirmed in status " + reservation.getStatus()
            );
        }

        Instant now = Instant.now();
        InventoryStock stock = stockRepository.findByProductIdAndWarehouseIdForUpdate(
                        reservation.getProduct().getId(),
                        reservation.getWarehouse().getId()
                )
                .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT, "Inventory stock missing for reservation"));

        if (!reservation.getExpiresAt().isAfter(now)) {
            reservation.markExpired(now);
            stock.releaseReservation(reservation.getQuantity());
            stockRepository.save(stock);
            reservationRepository.save(reservation);
            movementRepository.save(new StockMovement(
                    MovementType.EXPIRE,
                    stock,
                    null,
                    reservation,
                    reservation.getQuantity(),
                    reservation.getOrderReference(),
                    "Reservation expired before confirmation",
                    actor.userId(),
                    actor.email(),
                    MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
            ));
            cacheService.evictStockAfterCommit();
            throw new BusinessException(ErrorCode.CONFLICT, "Reservation has already expired");
        }

        stock.confirmReservation(reservation.getQuantity());
        reservation.markConfirmed(now);

        InventoryStock savedStock = stockRepository.save(stock);
        StockReservation savedReservation = reservationRepository.save(reservation);

        movementRepository.save(new StockMovement(
                MovementType.CONFIRM,
                savedStock,
                null,
                savedReservation,
                -savedReservation.getQuantity(),
                savedReservation.getOrderReference(),
                reason != null && !reason.isBlank() ? reason.trim() : "Reservation confirmed and on-hand stock deducted",
                actor.userId(),
                actor.email(),
                MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
        ));

        cacheService.evictStockAfterCommit();
        return InventoryMappers.toReservation(savedReservation);
    }

    @Override
    @Transactional
    public ReservationResponse release(UUID reservationId, String reason, ActorContext actor) {
        StockReservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Reservation not found"));

        if (reservation.getStatus() != ReservationStatus.RESERVED) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Reservation " + reservationId + " cannot be released in status " + reservation.getStatus()
            );
        }

        Instant now = Instant.now();
        InventoryStock stock = stockRepository.findByProductIdAndWarehouseIdForUpdate(
                        reservation.getProduct().getId(),
                        reservation.getWarehouse().getId()
                )
                .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT, "Inventory stock missing for reservation"));

        stock.releaseReservation(reservation.getQuantity());
        reservation.markReleased(now);

        InventoryStock savedStock = stockRepository.save(stock);
        StockReservation savedReservation = reservationRepository.save(reservation);

        movementRepository.save(new StockMovement(
                MovementType.RELEASE,
                savedStock,
                null,
                savedReservation,
                savedReservation.getQuantity(),
                savedReservation.getOrderReference(),
                reason != null && !reason.isBlank() ? reason.trim() : "Reservation manually released",
                actor.userId(),
                actor.email(),
                MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
        ));

        cacheService.evictStockAfterCommit();
        return InventoryMappers.toReservation(savedReservation);
    }

    @Override
    @Transactional
    public ReservationResponse reverseConfirmation(UUID reservationId, String reason, ActorContext actor) {
        StockReservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Reservation not found"));

        if (reservation.getStatus() != ReservationStatus.CONFIRMED) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Reservation " + reservationId + " cannot reverse confirmation in status " + reservation.getStatus()
            );
        }

        Instant now = Instant.now();
        InventoryStock stock = stockRepository.findByProductIdAndWarehouseIdForUpdate(
                        reservation.getProduct().getId(),
                        reservation.getWarehouse().getId()
                )
                .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT, "Inventory stock missing for reservation"));

        stock.reverseConfirmedReservation(reservation.getQuantity());
        reservation.markReversed(now);

        InventoryStock savedStock = stockRepository.save(stock);
        StockReservation savedReservation = reservationRepository.save(reservation);

        movementRepository.save(new StockMovement(
                MovementType.CONFIRM_REVERSAL,
                savedStock,
                null,
                savedReservation,
                savedReservation.getQuantity(),
                savedReservation.getOrderReference(),
                reason != null && !reason.isBlank() ? reason.trim() : "Confirmed reservation reversed during compensation",
                actor.userId(),
                actor.email(),
                MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
        ));

        cacheService.evictStockAfterCommit();
        return InventoryMappers.toReservation(savedReservation);
    }

    @Override
    @Transactional(readOnly = true)
    public ReservationResponse getReservation(UUID reservationId) {
        StockReservation reservation = reservationRepository.findWithDetailsById(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Reservation not found"));
        return InventoryMappers.toReservation(reservation);
    }

    @Override
    @Transactional(readOnly = true)
    public ReservationResponse getReservationByIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Idempotency key must not be blank");
        }
        StockReservation reservation = reservationRepository.findByIdempotencyKey(idempotencyKey.trim())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Reservation not found for idempotency key"));
        return InventoryMappers.toReservation(reservation);
    }

    @Transactional(readOnly = true)
    public PageResponse<ReservationResponse> listReservations(
            ReservationStatus status,
            UUID productId,
            UUID warehouseId,
            String search,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        Pageable pageable = InventoryMappers.buildPageable(page, size, sortBy, sortDir, RESERVATION_SORT_FIELDS, "createdAt");
        return InventoryMappers.toPage(
                reservationRepository.search(
                        status,
                        productId,
                        warehouseId,
                        InventoryMappers.normalizeLikePattern(search),
                        pageable
                ),
                InventoryMappers::toReservation
        );
    }

    public ExpirationSweepResponse expireDueReservations() {
        Instant now = Instant.now();
        int batchSize = Math.max(1, inventoryProperties.getReservation().getExpirationBatchSize());
        List<UUID> dueIds = reservationRepository.findDueReservationIds(now, PageRequest.of(0, batchSize));
        int expiredCount = 0;

        for (UUID reservationId : dueIds) {
            Boolean expired = expireSingleReservation(reservationId);
            if (Boolean.TRUE.equals(expired)) {
                expiredCount++;
            }
        }
        if (expiredCount > 0) {
            log.info("Expired {} due stock reservations across inventory warehouses", expiredCount);
        }
        return new ExpirationSweepResponse(expiredCount, now);
    }

    public boolean expireSingleReservation(UUID reservationId) {
        Boolean result = transactionTemplate.execute(status -> {
            Optional<StockReservation> lockedOpt = reservationRepository.findByIdForUpdate(reservationId);
            if (lockedOpt.isEmpty()) {
                return false;
            }
            StockReservation reservation = lockedOpt.get();
            Instant now = Instant.now();
            if (reservation.getStatus() != ReservationStatus.RESERVED || reservation.getExpiresAt().isAfter(now)) {
                return false;
            }

            InventoryStock stock = stockRepository.findByProductIdAndWarehouseIdForUpdate(
                    reservation.getProduct().getId(),
                    reservation.getWarehouse().getId()
            ).orElse(null);

            if (stock != null && stock.getReservedQuantity() >= reservation.getQuantity()) {
                stock.releaseReservation(reservation.getQuantity());
                stockRepository.save(stock);
            }
            reservation.markExpired(now);
            reservationRepository.save(reservation);

            if (stock != null) {
                movementRepository.save(new StockMovement(
                        MovementType.EXPIRE,
                        stock,
                        null,
                        reservation,
                        reservation.getQuantity(),
                        reservation.getOrderReference(),
                        "Scheduled reservation TTL expiration",
                        "SYSTEM",
                        "reservation-expiration-job@orderflow.local",
                        null
                ));
            }
            cacheService.evictStockAfterCommit();
            return true;
        });
        return Boolean.TRUE.equals(result);
    }

    private String computeRequestHash(ReserveStockRequest request) {
        String orderRef = request.orderReference() != null ? request.orderReference().trim() : "";
        String canonical = orderRef + "|" + request.productId() + "|" + request.warehouseId() + "|" + request.quantity();
        return InventoryMappers.sha256Hex(canonical);
    }
}
