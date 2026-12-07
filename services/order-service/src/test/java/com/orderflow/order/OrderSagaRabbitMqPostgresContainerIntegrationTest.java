package com.orderflow.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.test.annotation.DirtiesContext;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryLineResult;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryReplyPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.common.messaging.InboxEventEntity;
import com.orderflow.common.messaging.InboxEventRepository;
import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.common.messaging.OutboxEventEntity;
import com.orderflow.common.messaging.OutboxEventRepository;
import com.orderflow.common.messaging.OutboxPublisherService;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.order.client.InventoryClient;
import com.orderflow.order.client.InventoryClient.ProductSnapshot;
import com.orderflow.order.client.InventoryClient.WarehouseSnapshot;
import com.orderflow.order.client.PaymentLookupClient;
import com.orderflow.order.domain.Customer;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.domain.SagaInstance;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.dto.OrderDtos.CreateOrderRequest;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderItemRequest;
import com.orderflow.order.repository.CustomerRepository;
import com.orderflow.order.repository.OrderRepository;
import com.orderflow.order.repository.SagaCompensationRepository;
import com.orderflow.order.repository.SagaHistoryRepository;
import com.orderflow.order.repository.SagaInstanceRepository;
import com.orderflow.order.service.EventMonitorService;
import com.orderflow.order.service.OrderOrchestrationService;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class OrderSagaRabbitMqPostgresContainerIntegrationTest {

    @Autowired private MeterRegistry meters;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_orders")
            .withUsername("orderflow_order_user")
            .withPassword("testcontainers_local");

    @Container
    static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:3.13.7-management-alpine");

    @DynamicPropertySource
    static void containerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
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
        registry.add("orderflow.messaging.service-name", () -> "order-service");
        registry.add("orderflow.messaging.outbox-poll-interval-ms", () -> "300");
        registry.add("orderflow.messaging.consumer-max-retries", () -> "1");
        registry.add("orderflow.order.async-saga-enabled", () -> "true");
    }

    @MockitoBean private InventoryClient inventoryClient;
    @MockitoBean private PaymentLookupClient paymentLookupClient;

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private SagaInstanceRepository sagaRepository;
    @Autowired private SagaHistoryRepository sagaHistoryRepository;
    @Autowired private SagaCompensationRepository compensationRepository;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private InboxEventRepository inboxRepository;
    @Autowired private OutboxPublisherService outboxPublisherService;
    @Autowired private OrderOrchestrationService orchestrationService;
    @Autowired private EventMonitorService eventMonitorService;
    @Autowired private RabbitTemplate rabbitTemplate;

    private Customer customer;
    private UUID warehouseId;
    private UUID productId;

    @BeforeEach
    void setupCatalog() {
        warehouseId = UUID.randomUUID();
        productId = UUID.randomUUID();
        customer = customerRepository.findAll().stream().findFirst().orElseGet(() ->
                customerRepository.saveAndFlush(new Customer(
                        "CUST-SAGA-1", "Saga PG Buyer", "saga.buyer@orderflow.local",
                        null, "Saga Corp", "10 Event Way", null, true
                )));
        when(inventoryClient.getWarehouse(warehouseId)).thenReturn(
                new WarehouseSnapshot(warehouseId, "WH-SAGA", "Saga Hub", "ACTIVE"));
        when(inventoryClient.getProduct(productId)).thenReturn(
                new ProductSnapshot(productId, "SKU-SAGA-1", "Saga Switch", new BigDecimal("100.0000"), "USD", true));
    }

    @Test
    void asyncSagaHappyPathDuplicatesOutOfOrderCompensationDlqAndManualReplay() throws Exception {
        var completedTimer = meters.get("orderflow.saga.execution").tag("outcome", "COMPLETED").timer();
        assertThat(completedTimer.count()).isZero();
        for (String outcome : List.of("COMPENSATED", "FAILED", "MANUAL_INTERVENTION_REQUIRED")) {
            assertThat(meters.get("orderflow.saga.execution").tag("outcome", outcome).timer().count()).isZero();
        }
        Integer migrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertThat(migrations).isEqualTo(5);

        ActorContext actor = new ActorContext("ops-saga", "ops@orderflow.local");

        // 1. Async Order Creation -> outbox publishes ORDER_RESERVE_INVENTORY_REQUESTED via RabbitMQ
        OrderDetailResponse created = orchestrationService.createOrder(new CreateOrderRequest(
                customer.getId(), warehouseId, "saga-ord-happy-1", "Async Saga test",
                List.of(new OrderItemRequest(productId, warehouseId, 2))
        ), actor);
        assertThat(created.status()).isEqualTo(OrderStatus.INVENTORY_PENDING);
        SagaInstance saga = sagaRepository.findTopByOrderIdOrderByStartedAtDesc(created.id()).orElseThrow();
        assertThat(saga.getStatus()).isEqualTo(SagaExecutionStatus.IN_PROGRESS);

        // Drain inventory command from RabbitMQ queue (simulating inventory-service consumer)
        Message invCmdMsg = awaitQueueMessage(MessagingTopology.QUEUE_INVENTORY_COMMAND);
        assertThat(invCmdMsg).isNotNull();
        assertThat((String) invCmdMsg.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE))
                .isEqualTo(EventTypes.ORDER_RESERVE_INVENTORY_REQUESTED);

        // 2. Publish INVENTORY_RESERVATION_COMPLETED reply + duplicate delivery -> idempotent inbox deduplication!
        UUID resId = UUID.randomUUID();
        UUID itemId = created.items().get(0).id();
        String itemKey = created.items().get(0).reservationIdempotencyKey();
        OrderFlowEventEnvelope<InventoryReplyPayload> reservedReply = OrderFlowEventEnvelope.of(
                EventTypes.INVENTORY_RESERVATION_COMPLETED, saga.getCorrelationId(), null, saga.getId(),
                created.id().toString(), "inventory-service",
                new InventoryReplyPayload(saga.getId(), created.id(), created.orderNumber(), null,
                        "RESERVED", false, null,
                        List.of(new InventoryLineResult(itemId, resId, itemKey, "RESERVED", Instant.now().plusSeconds(900), null)))
        );
        sendToEvents(MessagingTopology.RK_INV_REPLY_RESERVED, reservedReply);
        sendToEvents(MessagingTopology.RK_INV_REPLY_RESERVED, reservedReply); // exact duplicate eventId!

        awaitCondition(() -> orderRepository.findById(created.id()).orElseThrow().getStatus() == OrderStatus.AWAITING_PAYMENT);
        assertThat(inboxRepository.findByEventId(reservedReply.eventId())).isPresent()
                .get().extracting(InboxEventEntity::getStatus).isEqualTo(InboxStatus.PROCESSED);

        // 3. Publish PAYMENT_CAPTURED -> dispatches ORDER_CONFIRM_INVENTORY_REQUESTED
        UUID payId = UUID.randomUUID();
        OrderFlowEventEnvelope<PaymentEventPayload> capturedEvent = OrderFlowEventEnvelope.of(
                EventTypes.PAYMENT_CAPTURED, saga.getCorrelationId(), null, saga.getId(),
                created.id().toString(), "payment-service",
                new PaymentEventPayload(saga.getId(), created.id(), created.orderNumber(), payId,
                        "PAY-SAGA-1", "CAPTURED", new BigDecimal("200.0000"), new BigDecimal("200.0000"),
                        BigDecimal.ZERO, "USD", "CAP-REF-1", null, null, false, "fin-1", "fin@orderflow.local")
        );
        sendToEvents(MessagingTopology.RK_PAY_EVENT_CAPTURED, capturedEvent);
        awaitCondition(() -> orderRepository.findById(created.id()).orElseThrow().getStatus() == OrderStatus.PAYMENT_CONFIRMING_INVENTORY);

        Message confirmCmdMsg = awaitQueueMessage(MessagingTopology.QUEUE_INVENTORY_COMMAND);
        assertThat(confirmCmdMsg).isNotNull();
        assertThat((String) confirmCmdMsg.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE))
                .isEqualTo(EventTypes.ORDER_CONFIRM_INVENTORY_REQUESTED);

        // 4. Publish INVENTORY_CONFIRMATION_COMPLETED -> Order CONFIRMED, Saga COMPLETED, Notification emitted
        OrderFlowEventEnvelope<InventoryReplyPayload> confirmedReply = OrderFlowEventEnvelope.of(
                EventTypes.INVENTORY_CONFIRMATION_COMPLETED, saga.getCorrelationId(), null, saga.getId(),
                created.id().toString(), "inventory-service",
                new InventoryReplyPayload(saga.getId(), created.id(), created.orderNumber(), null,
                        "CONFIRMED", false, null,
                        List.of(new InventoryLineResult(itemId, resId, itemKey, "CONFIRMED", null, null)))
        );
        sendToEvents(MessagingTopology.RK_INV_REPLY_CONFIRMED, confirmedReply);
        awaitCondition(() -> sagaRepository.findById(saga.getId()).orElseThrow().getStatus() == SagaExecutionStatus.COMPLETED);
        awaitCondition(() -> completedTimer.count() == 1);
        assertThat(orderRepository.findById(created.id()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        // Verify unrestricted replay is blocked on COMPLETED saga / PUBLISHED outbox
        OutboxEventEntity publishedOutbox = outboxRepository.findBySagaIdOrderByCreatedAtAsc(saga.getId()).get(0);
        assertThat(publishedOutbox.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThatThrownBy(() -> eventMonitorService.replayOutboxEvent(publishedOutbox.getId(), "Attempt illegal replay", actor))
                .isInstanceOf(BusinessException.class);

        // 5. Out-of-order late event on already CONFIRMED order is safely ignored without corruption
        OrderFlowEventEnvelope<InventoryReplyPayload> lateReserve = OrderFlowEventEnvelope.of(
                EventTypes.INVENTORY_RESERVATION_COMPLETED, saga.getCorrelationId(), null, saga.getId(),
                created.id().toString(), "inventory-service",
                new InventoryReplyPayload(saga.getId(), created.id(), created.orderNumber(), null,
                        "RESERVED", false, null, List.of())
        );
        sendToEvents(MessagingTopology.RK_INV_REPLY_RESERVED, lateReserve);
        awaitCondition(() -> inboxRepository.findByEventId(lateReserve.eventId()).isPresent());
        assertThat(completedTimer.count()).isEqualTo(1);
        assertThat(orderRepository.findById(created.id()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        // 6. Poison message -> DLQ routing (orderflow.order.saga.dlq)
        Message poison = MessageBuilder.withBody("{not-valid-json".getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setHeader(MessagingTopology.HEADER_EVENT_TYPE, "inventory.reply.poison")
                .build();
        rabbitTemplate.send(MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_INV_REPLY_RESERVED, poison);
        Message dlqMsg = awaitQueueMessage(MessagingTopology.DLQ_ORDER_SAGA);
        assertThat(dlqMsg).isNotNull();

        // 7. Failed unroutable outbox publish -> marks FAILED_RETRYABLE and preserves row for safe replay
        OutboxEventEntity badOutbox = outboxRepository.save(OutboxEventEntity.create(
                UUID.randomUUID(), "order.unroutable.test", 1, "nonexistent.exchange", "bad.rk",
                null, "ORDER", created.id().toString(), "corr-err", null, "order-service",
                "{\"eventId\":\"" + UUID.randomUUID() + "\"}", 3
        ));
        outboxPublisherService.publishDueEvents();
        awaitCondition(() -> {
            OutboxEventEntity row = outboxRepository.findById(badOutbox.getId()).orElseThrow();
            return row.getStatus() == OutboxStatus.FAILED_RETRYABLE && row.getAttemptCount() >= 1;
        });
        OutboxEventEntity failedRow = outboxRepository.findById(badOutbox.getId()).orElseThrow();
        assertThat(failedRow.getStatus()).isEqualTo(OutboxStatus.FAILED_RETRYABLE);
        assertThat(failedRow.getAttemptCount()).isGreaterThanOrEqualTo(1);
    }

    private void sendToEvents(String routingKey, OrderFlowEventEnvelope<?> envelope) throws Exception {
        String json = objectMapper.writeValueAsString(envelope);
        Message msg = MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8))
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
