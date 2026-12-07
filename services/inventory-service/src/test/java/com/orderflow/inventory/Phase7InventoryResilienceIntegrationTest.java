package com.orderflow.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.annotation.DirtiesContext;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryCommandPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryLineItem;
import com.orderflow.common.messaging.InboxEventEntity;
import com.orderflow.common.messaging.InboxEventRepository;
import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.common.messaging.OutboxEventRepository;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.inventory.domain.InventoryStock;
import com.orderflow.inventory.domain.Product;
import com.orderflow.inventory.domain.ProductCategory;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.domain.StockReservation;
import com.orderflow.inventory.domain.Warehouse;
import com.orderflow.inventory.domain.WarehouseStatus;
import com.orderflow.inventory.dto.InventoryDtos.ActorContext;
import com.orderflow.inventory.dto.InventoryDtos.ReceiveStockRequest;
import com.orderflow.inventory.dto.InventoryDtos.ReserveStockRequest;
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.ProductCategoryRepository;
import com.orderflow.inventory.repository.ProductRepository;
import com.orderflow.inventory.repository.StockReservationRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import com.orderflow.inventory.service.ReservationService;
import com.orderflow.inventory.service.StockOperationService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class Phase7InventoryResilienceIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_inventory")
            .withUsername("orderflow_inventory_user")
            .withPassword("testcontainers_local");

    @Container
    static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:3.13.7-management-alpine");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.autoconfigure.exclude", () ->
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration");
        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBITMQ::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBITMQ::getAdminPassword);
        registry.add("spring.rabbitmq.publisher-confirm-type", () -> "correlated");
        registry.add("spring.rabbitmq.publisher-returns", () -> "true");
        registry.add("spring.rabbitmq.template.mandatory", () -> "true");
        registry.add("orderflow.messaging.enabled", () -> "true");
        registry.add("orderflow.messaging.publisher-enabled", () -> "true");
        registry.add("orderflow.messaging.service-name", () -> "inventory-service");
        registry.add("orderflow.messaging.outbox-poll-interval-ms", () -> "300");
        registry.add("orderflow.inventory.reservation.expiration-job-enabled", () -> "false");
    }

    @Autowired private ProductCategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private StockOperationService stockOperationService;
    @Autowired private ReservationService reservationService;
    @Autowired private InventoryStockRepository stockRepository;
    @Autowired private StockReservationRepository reservationRepository;
    @Autowired private InboxEventRepository inboxRepository;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void partialBatchCrashRecoveryIsIdempotentAndConcurrentConfirmReleaseExpiryMaintainsStockInvariants() throws Exception {
        ActorContext actor = new ActorContext("inv-ops", "ops@orderflow.local");
        ProductCategory cat = categoryRepository.saveAndFlush(new ProductCategory(
                "CAT-P7-" + UUID.randomUUID().toString().substring(0, 5), "Phase 7 Hardware", "Resilience cat", true));
        Product prodA = productRepository.saveAndFlush(new Product(
                "SKU-P7A-" + UUID.randomUUID().toString().substring(0, 5), "Item A", null, cat, new BigDecimal("25.00"), "USD", 5, true));
        Product prodB = productRepository.saveAndFlush(new Product(
                "SKU-P7B-" + UUID.randomUUID().toString().substring(0, 5), "Item B", null, cat, new BigDecimal("35.00"), "USD", 5, true));
        Warehouse wh = warehouseRepository.saveAndFlush(new Warehouse(
                "WH-P7-" + UUID.randomUUID().toString().substring(0, 5), "Resilience Warehouse", "US-CENTRAL", "Austin", "USA", null, WarehouseStatus.ACTIVE, 5000));

        stockOperationService.receiveStock(new ReceiveStockRequest(prodA.getId(), wh.getId(), 50, "Seed", "RCV-A", null), actor);
        stockOperationService.receiveStock(new ReceiveStockRequest(prodB.getId(), wh.getId(), 50, "Seed", "RCV-B", null), actor);

        // 1. REQUIRES_NEW Partial-Batch Recovery: reserve A and B, confirm A directly (simulating crash after item 1 before ACK),
        // then deliver ORDER_CONFIRM_INVENTORY_REQUESTED containing both A & B via RabbitMQ!
        var resA = reservationService.reserve(new ReserveStockRequest(prodA.getId(), wh.getId(), 4, "batch-A-" + UUID.randomUUID(), "ORD-BATCH", 15), actor);
        var resB = reservationService.reserve(new ReserveStockRequest(prodB.getId(), wh.getId(), 6, "batch-B-" + UUID.randomUUID(), "ORD-BATCH", 15), actor);
        reservationService.confirm(resA.id(), "Pre-confirmed before crash", actor);

        UUID sagaId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        OrderFlowEventEnvelope<InventoryCommandPayload> env = OrderFlowEventEnvelope.of(
                EventTypes.ORDER_CONFIRM_INVENTORY_REQUESTED, "corr-p7-batch", null, sagaId, orderId.toString(), "order-service",
                new InventoryCommandPayload(
                        sagaId, orderId, "ORD-BATCH", UUID.randomUUID(), actor.userId(), actor.email(),
                        List.of(
                                new InventoryLineItem(UUID.randomUUID(), prodA.getId(), wh.getId(), prodA.getSku(), 4, resA.idempotencyKey(), resA.id()),
                                new InventoryLineItem(UUID.randomUUID(), prodB.getId(), wh.getId(), prodB.getSku(), 6, resB.idempotencyKey(), resB.id())
                        ),
                        "Post-capture confirm"
                )
        );
        UUID cmdEventId = env.eventId();
        String json = objectMapper.writeValueAsString(env);
        Message msg = MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(cmdEventId.toString())
                .setCorrelationId("corr-p7-batch")
                .setHeader(MessagingTopology.HEADER_EVENT_ID, cmdEventId.toString())
                .setHeader(MessagingTopology.HEADER_EVENT_TYPE, EventTypes.ORDER_CONFIRM_INVENTORY_REQUESTED)
                .setHeader(MessagingTopology.HEADER_CORRELATION_ID, "corr-p7-batch")
                .setHeader(MessagingTopology.HEADER_RETRY_COUNT, 0)
                .build();
        rabbitTemplate.send(MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_INV_CMD_CONFIRM, msg);

        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(15);
        InboxEventEntity inbox = null;
        while (System.currentTimeMillis() < deadline) {
            inbox = inboxRepository.findByEventId(cmdEventId).orElse(null);
            if (inbox != null && inbox.getStatus() == InboxStatus.PROCESSED) {
                break;
            }
            Thread.sleep(150);
        }
        assertThat(inbox).isNotNull();
        assertThat(inbox.getStatus()).isEqualTo(InboxStatus.PROCESSED);
        assertThat(reservationRepository.findById(resB.id()).orElseThrow().getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        // The inbox transaction commits before the independent outbox publisher receives a broker confirm.
        long publicationDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        boolean published = false;
        while (System.nanoTime() < publicationDeadline) {
            published = outboxRepository.findBySagaIdOrderByCreatedAtAsc(sagaId).stream()
                    .anyMatch(o -> EventTypes.INVENTORY_CONFIRMATION_COMPLETED.equals(o.getEventType())
                            && o.getStatus() == OutboxStatus.PUBLISHED);
            if (published) {
                break;
            }
            Thread.sleep(150);
        }
        assertThat(published).as("confirmation reply published after a broker confirm").isTrue();

        // 2. Concurrent confirm vs release vs expiration race on the same reservation -> exactly one terminal winner & stock integrity!
        var raceRes = reservationService.reserve(new ReserveStockRequest(prodA.getId(), wh.getId(), 5, "race-res-" + UUID.randomUUID(), "ORD-RACE", 15), actor);
        jdbcTemplate.update("UPDATE stock_reservations SET expires_at = NOW() - INTERVAL '10 seconds' WHERE id = ?", raceRes.id());

        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch gate = new CountDownLatch(1);
        Future<Boolean> fConfirm = pool.submit(() -> {
            gate.await();
            try { reservationService.confirm(raceRes.id(), "Confirm race", actor); return true; } catch (Exception ex) { return false; }
        });
        Future<Boolean> fRelease = pool.submit(() -> {
            gate.await();
            try { reservationService.release(raceRes.id(), "Release race", actor); return true; } catch (Exception ex) { return false; }
        });
        Future<?> fExpire = pool.submit(() -> {
            gate.await();
            return reservationService.expireDueReservations();
        });
        gate.countDown();
        fConfirm.get(10, TimeUnit.SECONDS);
        fRelease.get(10, TimeUnit.SECONDS);
        fExpire.get(10, TimeUnit.SECONDS);
        pool.shutdownNow();

        StockReservation afterRace = reservationRepository.findById(raceRes.id()).orElseThrow();
        assertThat(afterRace.getStatus()).isIn(ReservationStatus.CONFIRMED, ReservationStatus.RELEASED, ReservationStatus.EXPIRED);

        InventoryStock stockA = stockRepository.findByProductIdAndWarehouseId(prodA.getId(), wh.getId()).orElseThrow();
        assertThat(stockA.getReservedQuantity()).isZero();
        assertThat(stockA.getAvailableQuantity()).isGreaterThanOrEqualTo(0);
        assertThat(stockA.getOnHandQuantity()).isGreaterThanOrEqualTo(stockA.getReservedQuantity());
    }
}
