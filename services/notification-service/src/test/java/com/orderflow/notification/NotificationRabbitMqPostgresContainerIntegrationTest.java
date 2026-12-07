package com.orderflow.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.annotation.DirtiesContext;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.NotificationEventPayload;
import com.orderflow.common.messaging.InboxEventEntity;
import com.orderflow.common.messaging.InboxEventRepository;
import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.notification.domain.NotificationEntity;
import com.orderflow.notification.repository.NotificationDeliveryAttemptRepository;
import com.orderflow.notification.repository.NotificationRepository;
import com.orderflow.notification.service.NotificationProcessingService;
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

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class NotificationRabbitMqPostgresContainerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_notifications")
            .withUsername("orderflow_notification_user")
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
        registry.add("orderflow.messaging.enabled", () -> "true");
        registry.add("orderflow.messaging.publisher-enabled", () -> "false");
        registry.add("orderflow.messaging.service-name", () -> "notification-service");
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private NotificationDeliveryAttemptRepository attemptRepository;
    @Autowired private InboxEventRepository inboxRepository;
    @Autowired private NotificationProcessingService processingService;

    @Test
    void deliversDeduplicatesMarksReadAndRoutesPoisonToDlqOnRealRabbitMqAndPostgres() throws Exception {
        Integer migrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertThat(migrations).isEqualTo(2);

        UUID sagaId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        OrderFlowEventEnvelope<NotificationEventPayload> envelope = OrderFlowEventEnvelope.of(
                EventTypes.NOTIFICATION_ORDER_LIFECYCLE,
                "corr-notif-1",
                null,
                sagaId,
                orderId.toString(),
                "order-service",
                new NotificationEventPayload(
                        sagaId, orderId, "ORD-NOTIF-100", null,
                        "ORDER_CONFIRMED", "user-1", "buyer@orderflow.local",
                        "Order ORD-NOTIF-100 confirmed",
                        "Order payment captured and inventory confirmed.", "INFO"
                )
        );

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

        // Publish duplicate copies of exact same eventId
        rabbitTemplate.send(MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_NOTIF_ORDER_EVENT, msg);
        rabbitTemplate.send(MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_NOTIF_ORDER_EVENT, msg);

        for (int i = 0; i < 40; i++) {
            if (notificationRepository.findByEventId(envelope.eventId()).isPresent()) break;
            TimeUnit.MILLISECONDS.sleep(150);
        }

        NotificationEntity saved = notificationRepository.findByEventId(envelope.eventId()).orElseThrow();
        assertThat(notificationRepository.count()).isEqualTo(1L);
        assertThat(attemptRepository.findByNotificationIdOrderByAttemptedAtAsc(saved.getId())).hasSize(2);
        assertThat(inboxRepository.findByEventId(envelope.eventId())).isPresent()
                .get().extracting(InboxEventEntity::getStatus).isEqualTo(InboxStatus.PROCESSED);

        // Mark read & verify summary
        processingService.markAsRead(saved.getId());
        assertThat(processingService.getSummary().unreadCount()).isZero();

        // Poison message routes cleanly to notification DLQ
        Message poison = MessageBuilder.withBody("bad-json".getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setHeader(MessagingTopology.HEADER_EVENT_TYPE, EventTypes.NOTIFICATION_ORDER_LIFECYCLE)
                .build();
        rabbitTemplate.send(MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_NOTIF_ORDER_EVENT, poison);

        Message dlqMsg = null;
        for (int i = 0; i < 30; i++) {
            dlqMsg = rabbitTemplate.receive(MessagingTopology.DLQ_NOTIFICATION_EVENT, 250);
            if (dlqMsg != null) break;
        }
        assertThat(dlqMsg).isNotNull();
    }
}
