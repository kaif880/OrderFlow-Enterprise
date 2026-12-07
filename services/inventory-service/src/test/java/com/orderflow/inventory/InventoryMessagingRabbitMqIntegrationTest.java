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
import com.orderflow.common.messaging.OutboxEventEntity;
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
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.ProductCategoryRepository;
import com.orderflow.inventory.repository.ProductRepository;
import com.orderflow.inventory.repository.StockReservationRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import com.orderflow.inventory.service.StockOperationService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class InventoryMessagingRabbitMqIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_inventory")
            .withUsername("orderflow_inventory_user")
            .withPassword("testcontainers_local");

    @Container
    static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:3.13.7-management-alpine");

    @DynamicPropertySource
    static void containerProps(DynamicPropertyRegistry registry) {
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
        registry.add("orderflow.messaging.consumer-max-retries", () -> "1");
    }

    @Autowired private ObjectMapper objectMapper;
    @Autowired private ProductCategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private InventoryStockRepository stockRepository;
    @Autowired private StockReservationRepository reservationRepository;
    @Autowired private StockOperationService stockOperationService;
    @Autowired private InboxEventRepository inboxRepository;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private RabbitTemplate rabbitTemplate;

    @Test
    void inventoryCommandConsumerHandlesDuplicateReserveConfirmAndInsufficientStockIdempotently() throws Exception {
        ProductCategory category = categoryRepository.findAll().get(0);
        Product product = productRepository.saveAndFlush(new Product(
                "SKU-RMQ-INV-1", "RabbitMQ Switch", "Idempotent messaging inventory test",
                category, new BigDecimal("79.00"), "USD", 2, true
        ));
        Warehouse wh = warehouseRepository.saveAndFlush(new Warehouse(
                "WH-RMQ-1", "RabbitMQ Hub", "US-EAST", "Newark", "USA", null, WarehouseStatus.ACTIVE, 1000
        ));
        stockOperationService.receiveStock(new ReceiveStockRequest(
                product.getId(), wh.getId(), 10, "Initial 10 units", "INIT-RMQ-10", null
        ), new ActorContext("ops-1", "ops@orderflow.local"));

        UUID sagaId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        String itemKey = "rmq-inv-res-" + orderId;

        // 1. Send duplicate ORDER_RESERVE_INVENTORY_REQUESTED with same eventId -> must reserve only ONCE (3 units)
        OrderFlowEventEnvelope<InventoryCommandPayload> reserveCmd = OrderFlowEventEnvelope.of(
                EventTypes.ORDER_RESERVE_INVENTORY_REQUESTED, "corr-rmq-inv-1", null, sagaId,
                orderId.toString(), "order-service",
                new InventoryCommandPayload(
                        sagaId, orderId, "ORD-RMQ-1", UUID.randomUUID(), "ops-1", "ops@orderflow.local",
                        List.of(new InventoryLineItem(itemId, product.getId(), wh.getId(), product.getSku(), 3, itemKey, null)),
                        "Reserve 3 units"
                )
        );
        sendCommand(MessagingTopology.RK_INV_CMD_RESERVE, reserveCmd);
        sendCommand(MessagingTopology.RK_INV_CMD_RESERVE, reserveCmd);

        awaitCondition(() -> inboxRepository.findByEventId(reserveCmd.eventId())
                .map(e -> e.getStatus() == InboxStatus.PROCESSED).orElse(false));
        awaitCondition(() -> outboxRepository.findBySagaIdOrderByCreatedAtAsc(sagaId).stream()
                .anyMatch(o -> o.getEventType().equals(EventTypes.INVENTORY_RESERVATION_COMPLETED)
                        && o.getStatus() == OutboxStatus.PUBLISHED));

        InventoryStock afterReserve = stockRepository.findByProductIdAndWarehouseId(product.getId(), wh.getId()).orElseThrow();
        assertThat(afterReserve.getOnHandQuantity()).isEqualTo(10);
        assertThat(afterReserve.getReservedQuantity()).isEqualTo(3);
        assertThat(afterReserve.getAvailableQuantity()).isEqualTo(7);

        StockReservation reservation = reservationRepository.findByIdempotencyKey(itemKey).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RESERVED);

        Message reservedReplyMsg = awaitQueueMessage(MessagingTopology.QUEUE_ORDER_SAGA);
        assertThat(reservedReplyMsg).isNotNull();
        assertThat((String) reservedReplyMsg.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE))
                .isEqualTo(EventTypes.INVENTORY_RESERVATION_COMPLETED);

        // 2. Send duplicate ORDER_CONFIRM_INVENTORY_REQUESTED -> must confirm only ONCE (onHand=7, reserved=0)
        OrderFlowEventEnvelope<InventoryCommandPayload> confirmCmd = OrderFlowEventEnvelope.of(
                EventTypes.ORDER_CONFIRM_INVENTORY_REQUESTED, "corr-rmq-inv-1", reserveCmd.eventId().toString(), sagaId,
                orderId.toString(), "order-service",
                new InventoryCommandPayload(
                        sagaId, orderId, "ORD-RMQ-1", UUID.randomUUID(), "ops-1", "ops@orderflow.local",
                        List.of(new InventoryLineItem(itemId, product.getId(), wh.getId(), product.getSku(), 3, itemKey, reservation.getId())),
                        "Confirm 3 units"
                )
        );
        sendCommand(MessagingTopology.RK_INV_CMD_CONFIRM, confirmCmd);
        sendCommand(MessagingTopology.RK_INV_CMD_CONFIRM, confirmCmd);

        awaitCondition(() -> inboxRepository.findByEventId(confirmCmd.eventId())
                .map(e -> e.getStatus() == InboxStatus.PROCESSED).orElse(false));
        awaitCondition(() -> outboxRepository.findBySagaIdOrderByCreatedAtAsc(sagaId).stream()
                .anyMatch(o -> o.getEventType().equals(EventTypes.INVENTORY_CONFIRMATION_COMPLETED)
                        && o.getStatus() == OutboxStatus.PUBLISHED));

        InventoryStock afterConfirm = stockRepository.findByProductIdAndWarehouseId(product.getId(), wh.getId()).orElseThrow();
        assertThat(afterConfirm.getOnHandQuantity()).isEqualTo(7);
        assertThat(afterConfirm.getReservedQuantity()).isEqualTo(0);
        assertThat(afterConfirm.getAvailableQuantity()).isEqualTo(7);

        // 3. Insufficient stock request emits INVENTORY_RESERVATION_REJECTED without corrupting stock
        UUID failSagaId = UUID.randomUUID();
        UUID failOrderId = UUID.randomUUID();
        OrderFlowEventEnvelope<InventoryCommandPayload> failCmd = OrderFlowEventEnvelope.of(
                EventTypes.ORDER_RESERVE_INVENTORY_REQUESTED, "corr-rmq-inv-fail", null, failSagaId,
                failOrderId.toString(), "order-service",
                new InventoryCommandPayload(
                        failSagaId, failOrderId, "ORD-RMQ-FAIL", UUID.randomUUID(), "ops-1", "ops@orderflow.local",
                        List.of(new InventoryLineItem(UUID.randomUUID(), product.getId(), wh.getId(), product.getSku(), 50, "rmq-fail-" + failOrderId, null)),
                        "Reserve 50 units (exceeds 7)"
                )
        );
        sendCommand(MessagingTopology.RK_INV_CMD_RESERVE, failCmd);

        awaitCondition(() -> outboxRepository.findBySagaIdOrderByCreatedAtAsc(failSagaId).stream()
                .anyMatch(o -> o.getEventType().equals(EventTypes.INVENTORY_RESERVATION_REJECTED)
                        && o.getStatus() == OutboxStatus.PUBLISHED));
        assertThat(inboxRepository.findByEventId(reserveCmd.eventId())).get()
                .extracting(InboxEventEntity::getStatus).isEqualTo(InboxStatus.PROCESSED);
        assertThat(outboxRepository.findBySagaIdOrderByCreatedAtAsc(sagaId))
                .filteredOn(o -> o.getStatus() == OutboxStatus.PUBLISHED).hasSize(2);
    }

    private void sendCommand(String routingKey, OrderFlowEventEnvelope<InventoryCommandPayload> envelope) throws Exception {
        Message msg = MessageBuilder.withBody(objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(envelope.eventId().toString())
                .setHeader(MessagingTopology.HEADER_EVENT_ID, envelope.eventId().toString())
                .setHeader(MessagingTopology.HEADER_EVENT_TYPE, envelope.eventType())
                .setHeader(MessagingTopology.HEADER_CORRELATION_ID, envelope.correlationId())
                .setHeader(MessagingTopology.HEADER_RETRY_COUNT, 0)
                .build();
        rabbitTemplate.send(MessagingTopology.EXCHANGE_EVENTS, routingKey, msg);
    }

    private Message awaitQueueMessage(String queueName) throws InterruptedException {
        for (int i = 0; i < 40; i++) {
            Message msg = rabbitTemplate.receive(queueName, 250);
            if (msg != null) return msg;
            TimeUnit.MILLISECONDS.sleep(100);
        }
        return null;
    }

    private static void awaitCondition(Check check) throws Exception {
        for (int i = 0; i < 40; i++) {
            if (check.test()) return;
            TimeUnit.MILLISECONDS.sleep(150);
        }
        assertThat(check.test()).isTrue();
    }

    @FunctionalInterface
    private interface Check {
        boolean test() throws Exception;
    }
}
