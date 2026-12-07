package com.orderflow.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.annotation.DirtiesContext;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentCommandPayload;
import com.orderflow.common.messaging.InboxEventEntity;
import com.orderflow.common.messaging.InboxEventRepository;
import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.common.messaging.OutboxEventRepository;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.payment.domain.Payment;
import com.orderflow.payment.domain.PaymentStatus;
import com.orderflow.payment.domain.SimulationScenario;
import com.orderflow.payment.dto.PaymentDtos.ActorContext;
import com.orderflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.repository.PaymentRepository;
import com.orderflow.payment.repository.RefundRepository;
import com.orderflow.payment.service.PaymentOrchestrationService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class PaymentMessagingRabbitMqIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_payments")
            .withUsername("orderflow_payment_user")
            .withPassword("testcontainers_local");

    @Container
    static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:3.13.7-management-alpine");

    private static final HttpServer MOCK_HTTP;

    static {
        try {
            MOCK_HTTP = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            MOCK_HTTP.createContext("/api/v1/auth/internal/service-token", ex -> {
                byte[] out = """
                        {"success":true,"data":{"tokenType":"Bearer","accessToken":"pay-rmq-jwt","expiresInSeconds":300,"scopes":["PAYMENT_ORCHESTRATION"]}}
                        """.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });
            MOCK_HTTP.createContext("/api/v1/orders/internal/", ex -> {
                String[] parts = ex.getRequestURI().getPath().split("/");
                String orderId = parts[5];
                String action = parts[6];
                String body = ("payment-context".equals(action) || "payment-lock".equals(action))
                        ? """
                          {"success":true,"data":{"orderId":"%s","orderNumber":"ORD-PAY-RMQ","customerId":"11111111-1111-4111-8111-111111111111","orderStatus":"%s","totalAmount":100.0000,"currency":"USD","reservationExpiresAt":"%s"}}
                          """.formatted(orderId, "payment-lock".equals(action) ? "PAYMENT_PENDING" : "AWAITING_PAYMENT", Instant.now().plusSeconds(600))
                        : """
                          {"success":true,"data":{"orderId":"%s","orderNumber":"ORD-PAY-RMQ","orderStatus":"OK"}}
                          """.formatted(orderId);
                byte[] out = body.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });
            MOCK_HTTP.start();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterAll
    static void stopHttp() {
        MOCK_HTTP.stop(0);
    }

    @DynamicPropertySource
    static void containerProps(DynamicPropertyRegistry registry) {
        int port = MOCK_HTTP.getAddress().getPort();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.autoconfigure.exclude", () ->
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration");
        registry.add("orderflow.payment.order.base-url", () -> "http://localhost:" + port);
        registry.add("orderflow.payment.service-auth.auth-base-url", () -> "http://localhost:" + port);
        registry.add("orderflow.payment.service-auth.client-id", () -> "payment-service");
        registry.add("orderflow.payment.service-auth.client-secret", () -> "rmq-test-secret");
        registry.add("orderflow.payment.simulation.controls-enabled", () -> "true");
        registry.add("orderflow.payment.async-confirmation-enabled", () -> "true");
        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBITMQ::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBITMQ::getAdminPassword);
        registry.add("spring.rabbitmq.publisher-confirm-type", () -> "correlated");
        registry.add("spring.rabbitmq.publisher-returns", () -> "true");
        registry.add("spring.rabbitmq.template.mandatory", () -> "true");
        registry.add("orderflow.messaging.enabled", () -> "true");
        registry.add("orderflow.messaging.publisher-enabled", () -> "true");
        registry.add("orderflow.messaging.service-name", () -> "payment-service");
        registry.add("orderflow.messaging.outbox-poll-interval-ms", () -> "300");
        registry.add("orderflow.messaging.consumer-max-retries", () -> "1");
    }

    @Autowired private ObjectMapper objectMapper;
    @Autowired private PaymentOrchestrationService orchestrationService;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private InboxEventRepository inboxRepository;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private RabbitTemplate rabbitTemplate;

    @Test
    void paymentPublishesCapturedEventAndExecutesCompensatingRefundCommandIdempotently() throws Exception {
        UUID orderId = UUID.randomUUID();
        PaymentDetailResponse created = orchestrationService.createPayment(new CreatePaymentRequest(
                orderId, "pay-rmq-1", "CARD", "tok_visa_4111", true, SimulationScenario.SUCCESS
        ), new ActorContext("fin-1", "fin@orderflow.local"));
        assertThat(created.status()).isEqualTo(PaymentStatus.CAPTURED);

        Message capturedMsg = awaitQueueMessage(MessagingTopology.QUEUE_ORDER_SAGA);
        assertThat(capturedMsg).isNotNull();
        assertThat((String) capturedMsg.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE))
                .isEqualTo(EventTypes.PAYMENT_CAPTURED);

        // Send duplicate ORDER_REFUND_PAYMENT_REQUESTED -> must create exactly ONE refund!
        UUID sagaId = UUID.randomUUID();
        OrderFlowEventEnvelope<PaymentCommandPayload> refundCmd = OrderFlowEventEnvelope.of(
                EventTypes.ORDER_REFUND_PAYMENT_REQUESTED, "corr-pay-comp-1", null, sagaId,
                orderId.toString(), "order-service",
                new PaymentCommandPayload(
                        sagaId, orderId, "ORD-PAY-RMQ", created.id(),
                        new BigDecimal("100.0000"), "USD", "comp-refund-" + sagaId,
                        "Saga compensation after confirmation failure", true, true,
                        "ORDER_SAGA", "order-saga@orderflow.local"
                )
        );
        sendCommand(MessagingTopology.RK_PAY_CMD_REFUND, refundCmd);
        sendCommand(MessagingTopology.RK_PAY_CMD_REFUND, refundCmd);

        awaitCondition(() -> inboxRepository.findByEventId(refundCmd.eventId())
                .map(e -> e.getStatus() == InboxStatus.PROCESSED).orElse(false));
        awaitCondition(() -> outboxRepository.findAll().stream()
                .anyMatch(o -> o.getAggregateId().equals(orderId.toString())
                        && o.getEventType().equals(EventTypes.PAYMENT_REFUNDED)
                        && o.getStatus() == OutboxStatus.PUBLISHED));

        Payment updated = paymentRepository.findById(created.id()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(updated.getRefundedAmount()).isEqualByComparingTo("100.0000");
        assertThat(refundRepository.count()).isEqualTo(1L);
        assertThat(inboxRepository.findByEventId(refundCmd.eventId())).get()
                .extracting(InboxEventEntity::getStatus).isEqualTo(InboxStatus.PROCESSED);

        Message refundedMsg = awaitQueueMessage(MessagingTopology.QUEUE_ORDER_SAGA);
        assertThat(refundedMsg).isNotNull();
        assertThat((String) refundedMsg.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE))
                .isEqualTo(EventTypes.PAYMENT_REFUNDED);
    }

    private void sendCommand(String routingKey, OrderFlowEventEnvelope<PaymentCommandPayload> envelope) throws Exception {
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
