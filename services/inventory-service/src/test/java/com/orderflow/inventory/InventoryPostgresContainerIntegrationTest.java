package com.orderflow.inventory;

import com.orderflow.common.contract.BusinessException;
import org.springframework.test.annotation.DirtiesContext;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.inventory.domain.InventoryStock;
import com.orderflow.inventory.domain.Product;
import com.orderflow.inventory.domain.ProductCategory;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.domain.StockReservation;
import com.orderflow.inventory.domain.Warehouse;
import com.orderflow.inventory.domain.WarehouseStatus;
import com.orderflow.inventory.dto.InventoryDtos.ActorContext;
import com.orderflow.inventory.dto.InventoryDtos.ReceiveStockRequest;
import com.orderflow.inventory.dto.InventoryDtos.ReservationResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReserveStockRequest;
import com.orderflow.inventory.dto.InventoryDtos.TransferStockRequest;
import com.orderflow.inventory.repository.InventoryAdjustmentRepository;
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.ProductCategoryRepository;
import com.orderflow.inventory.repository.ProductRepository;
import com.orderflow.inventory.repository.StockMovementRepository;
import com.orderflow.inventory.repository.StockReservationRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import com.orderflow.inventory.service.ReservationService;
import com.orderflow.inventory.service.StockOperationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class InventoryPostgresContainerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_inventory")
            .withUsername("orderflow_inventory_user")
            .withPassword("testcontainers_local");

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ProductCategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private InventoryStockRepository stockRepository;
    @Autowired private StockReservationRepository reservationRepository;
    @Autowired private StockMovementRepository movementRepository;
    @Autowired private InventoryAdjustmentRepository adjustmentRepository;
    @Autowired private StockOperationService stockOperationService;
    @Autowired private ReservationService reservationService;

    @Test
    void flywayConstraintsAndMandatoryConcurrentReservationScenariosHoldOnPostgres16() throws Exception {
        Integer migrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertThat(migrations).isEqualTo(5);
        assertThat(categoryRepository.count()).isGreaterThanOrEqualTo(4);

        ProductCategory category = categoryRepository.findAll().get(0);
        Product product = productRepository.saveAndFlush(new Product(
                "SKU-CONC-100",
                "Concurrent Stress SKU",
                "PostgreSQL row locking stress item",
                category,
                new BigDecimal("49.99"),
                "USD",
                5,
                true
        ));
        Warehouse whPrimary = warehouseRepository.saveAndFlush(new Warehouse(
                "WH-CONC-1", "Primary Concurrent Hub", "US-EAST", "Newark", "USA", null, WarehouseStatus.ACTIVE, 1000
        ));
        Warehouse whSecondary = warehouseRepository.saveAndFlush(new Warehouse(
                "WH-CONC-2", "Secondary Concurrent Hub", "US-WEST", "Reno", "USA", null, WarehouseStatus.ACTIVE, 1000
        ));

        ActorContext actor = new ActorContext("test-actor", "ops@orderflow.local");
        stockOperationService.receiveStock(new ReceiveStockRequest(
                product.getId(), whPrimary.getId(), 100, "Initial 100 units for concurrency test", "INIT-100", null
        ), actor);

        // PostgreSQL CHECK constraint blocks direct invariant violations at SQL level
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE inventory_stock SET available_quantity = -1 WHERE product_id = ? AND warehouse_id = ?",
                product.getId(), whPrimary.getId()))
                .isInstanceOf(Exception.class);

        // Mandatory Scenario 1: 20 concurrent reservations of 10 units each against 100 available units
        int totalThreads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ErrorCode>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < totalThreads; i++) {
                final String key = "conc-res-" + i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        reservationService.reserve(new ReserveStockRequest(
                                product.getId(), whPrimary.getId(), 10, key, "ORD-CONC-" + key, 15
                        ), actor);
                        return null;
                    } catch (BusinessException ex) {
                        return ex.getErrorCode();
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int succeeded = 0;
            int insufficient = 0;
            for (Future<ErrorCode> future : futures) {
                ErrorCode err = future.get(20, TimeUnit.SECONDS);
                if (err == null) {
                    succeeded++;
                } else {
                    assertThat(err).isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
                    insufficient++;
                }
            }
            assertThat(succeeded).isEqualTo(10);
            assertThat(insufficient).isEqualTo(10);
        } finally {
            pool.shutdownNow();
        }

        InventoryStock afterReserveStorm = stockRepository.findByProductIdAndWarehouseId(product.getId(), whPrimary.getId())
                .orElseThrow();
        assertThat(afterReserveStorm.getOnHandQuantity()).isEqualTo(100);
        assertThat(afterReserveStorm.getReservedQuantity()).isEqualTo(100);
        assertThat(afterReserveStorm.getAvailableQuantity()).isEqualTo(0);
        assertThat(reservationRepository.countByStatus(ReservationStatus.RESERVED)).isEqualTo(10);

        // Scenario 2: Competing confirm vs release on active reservations
        List<StockReservation> activeList = reservationRepository
                .search(ReservationStatus.RESERVED, product.getId(), whPrimary.getId(), null,
                        org.springframework.data.domain.Pageable.ofSize(10))
                .getContent();
        UUID raceId = activeList.get(0).getId();

        ExecutorService racePool = Executors.newFixedThreadPool(2);
        CountDownLatch raceReady = new CountDownLatch(2);
        CountDownLatch raceGo = new CountDownLatch(1);
        try {
            Callable<Boolean> doConfirm = () -> {
                raceReady.countDown();
                raceGo.await(5, TimeUnit.SECONDS);
                try {
                    reservationService.confirm(raceId, "Concurrent confirm", actor);
                    return true;
                } catch (BusinessException ex) {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
                    return false;
                }
            };
            Callable<Boolean> doRelease = () -> {
                raceReady.countDown();
                raceGo.await(5, TimeUnit.SECONDS);
                try {
                    reservationService.release(raceId, "Concurrent release", actor);
                    return true;
                } catch (BusinessException ex) {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
                    return false;
                }
            };

            Future<Boolean> cRes = racePool.submit(doConfirm);
            Future<Boolean> rRes = racePool.submit(doRelease);
            assertThat(raceReady.await(5, TimeUnit.SECONDS)).isTrue();
            raceGo.countDown();

            List<Boolean> outcomes = List.of(cRes.get(15, TimeUnit.SECONDS), rRes.get(15, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(true, false);
        } finally {
            racePool.shutdownNow();
        }

        StockReservation winnerState = reservationRepository.findById(raceId).orElseThrow();
        InventoryStock postRaceStock = stockRepository.findByProductIdAndWarehouseId(product.getId(), whPrimary.getId())
                .orElseThrow();
        if (winnerState.getStatus() == ReservationStatus.CONFIRMED) {
            assertThat(postRaceStock.getOnHandQuantity()).isEqualTo(90);
            assertThat(postRaceStock.getReservedQuantity()).isEqualTo(90);
            assertThat(postRaceStock.getAvailableQuantity()).isEqualTo(0);
        } else {
            assertThat(winnerState.getStatus()).isEqualTo(ReservationStatus.RELEASED);
            assertThat(postRaceStock.getOnHandQuantity()).isEqualTo(100);
            assertThat(postRaceStock.getReservedQuantity()).isEqualTo(90);
            assertThat(postRaceStock.getAvailableQuantity()).isEqualTo(10);
        }

        // Scenario 3: Multi-instance concurrent expiration sweep vs confirm on an expired reservation
        UUID expId = activeList.get(1).getId();
        StockReservation expRow = reservationRepository.findById(expId).orElseThrow();
        ReflectionTestUtils.setField(expRow, "expiresAt", Instant.now().minusSeconds(60));
        reservationRepository.saveAndFlush(expRow);

        ExecutorService expPool = Executors.newFixedThreadPool(3);
        CountDownLatch expReady = new CountDownLatch(3);
        CountDownLatch expGo = new CountDownLatch(1);
        try {
            Callable<Integer> sweepTask = () -> {
                expReady.countDown();
                expGo.await(5, TimeUnit.SECONDS);
                return reservationService.expireDueReservations().expiredCount();
            };
            Callable<Integer> confirmLateTask = () -> {
                expReady.countDown();
                expGo.await(5, TimeUnit.SECONDS);
                try {
                    reservationService.confirm(expId, "Late confirm", actor);
                    return 1;
                } catch (BusinessException ex) {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
                    return 0;
                }
            };
            Future<Integer> s1 = expPool.submit(sweepTask);
            Future<Integer> s2 = expPool.submit(sweepTask);
            Future<Integer> cLate = expPool.submit(confirmLateTask);
            assertThat(expReady.await(5, TimeUnit.SECONDS)).isTrue();
            expGo.countDown();

            int totalExpired = s1.get(15, TimeUnit.SECONDS) + s2.get(15, TimeUnit.SECONDS);
            int lateConfirmed = cLate.get(15, TimeUnit.SECONDS);
            assertThat(lateConfirmed).isEqualTo(0);
            assertThat(totalExpired).isLessThanOrEqualTo(1);
        } finally {
            expPool.shutdownNow();
        }

        StockReservation afterExpRow = reservationRepository.findById(expId).orElseThrow();
        assertThat(afterExpRow.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
        InventoryStock postExpStock = stockRepository.findByProductIdAndWarehouseId(product.getId(), whPrimary.getId())
                .orElseThrow();
        assertThat(postExpStock.getReservedQuantity()).isEqualTo(80);
        assertThat(postExpStock.getAvailableQuantity())
                .isEqualTo(postExpStock.getOnHandQuantity() - postExpStock.getReservedQuantity());

        // Scenario 4: Bidirectional concurrent warehouse transfers without deadlock
        stockOperationService.receiveStock(new ReceiveStockRequest(
                product.getId(), whPrimary.getId(), 50, "Transfer seed A", "SEED-A", null
        ), actor);
        stockOperationService.receiveStock(new ReceiveStockRequest(
                product.getId(), whSecondary.getId(), 50, "Transfer seed B", "SEED-B", null
        ), actor);
        long combinedBefore = stockRepository.findByProductIdAndWarehouseId(product.getId(), whPrimary.getId()).orElseThrow().getOnHandQuantity()
                + stockRepository.findByProductIdAndWarehouseId(product.getId(), whSecondary.getId()).orElseThrow().getOnHandQuantity();

        ExecutorService xferPool = Executors.newFixedThreadPool(4);
        CountDownLatch xReady = new CountDownLatch(4);
        CountDownLatch xGo = new CountDownLatch(1);
        try {
            List<Future<Void>> xFutures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                boolean forward = (i % 2 == 0);
                xFutures.add(xferPool.submit(() -> {
                    xReady.countDown();
                    xGo.await(5, TimeUnit.SECONDS);
                    stockOperationService.transferStock(new TransferStockRequest(
                            product.getId(),
                            forward ? whPrimary.getId() : whSecondary.getId(),
                            forward ? whSecondary.getId() : whPrimary.getId(),
                            5,
                            "Bidirectional concurrent transfer",
                            null,
                            null
                    ), actor);
                    return null;
                }));
            }
            assertThat(xReady.await(5, TimeUnit.SECONDS)).isTrue();
            xGo.countDown();
            for (Future<Void> f : xFutures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            xferPool.shutdownNow();
        }

        long combinedAfter = stockRepository.findByProductIdAndWarehouseId(product.getId(), whPrimary.getId()).orElseThrow().getOnHandQuantity()
                + stockRepository.findByProductIdAndWarehouseId(product.getId(), whSecondary.getId()).orElseThrow().getOnHandQuantity();
        assertThat(combinedAfter).isEqualTo(combinedBefore);

        // Scenario 5: PostgreSQL Criteria search queries handle nullable & populated filters safely
        var page = org.springframework.data.domain.Pageable.ofSize(10);
        assertThat(categoryRepository.search(null, null, page).getTotalElements()).isGreaterThanOrEqualTo(4);
        assertThat(categoryRepository.search("%elec%", true, page).getTotalElements()).isGreaterThanOrEqualTo(1);
        assertThat(productRepository.search(null, null, null, page).getTotalElements()).isEqualTo(1);
        assertThat(productRepository.search("%conc%", category.getId(), true, page).getTotalElements()).isEqualTo(1);
        assertThat(warehouseRepository.search(null, null, null, page).getTotalElements()).isEqualTo(2);
        assertThat(warehouseRepository.search("%conc%", WarehouseStatus.ACTIVE, "us-east", page).getTotalElements()).isEqualTo(1);
        assertThat(stockRepository.search(null, null, null, false, false, page).getTotalElements()).isEqualTo(2);
        assertThat(reservationRepository.search(null, null, null, null, page).getTotalElements()).isEqualTo(10);
        assertThat(movementRepository.search(null, null, null, null, page).getTotalElements()).isGreaterThan(0);
        assertThat(adjustmentRepository.search(null, null, null, page).getTotalElements()).isGreaterThan(0);
    }
}
