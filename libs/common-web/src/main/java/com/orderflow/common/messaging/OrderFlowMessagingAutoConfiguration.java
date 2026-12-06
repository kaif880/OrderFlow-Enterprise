package com.orderflow.common.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.metrics.SnapshotMeters;
import com.orderflow.common.metrics.SnapshotMeters.Reading;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.persistence.EntityManager;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.amqp.ConnectionFactoryCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

/**
 * Shared RabbitMQ durable topology, publisher-confirm {@link RabbitTemplate},
 * manual-ACK listener container factory, and transactional Outbox/Inbox beans.
 */
@AutoConfiguration
@ConditionalOnClass({RabbitTemplate.class, JpaRepository.class})
@ConditionalOnProperty(name = "orderflow.messaging.enabled", havingValue = "true")
@EnableConfigurationProperties(MessagingProperties.class)
public class OrderFlowMessagingAutoConfiguration {

    @Bean
    public ConnectionFactoryCustomizer orderFlowBrokerTimeouts(MessagingProperties properties) {
        return factory -> {
            int timeoutMs = Math.toIntExact(properties.getPublishConfirmTimeoutMs());
            factory.setHandshakeTimeout(timeoutMs);
            factory.setChannelRpcTimeout(timeoutMs);
            factory.setConnectionTimeout(Math.min(factory.getConnectionTimeout(), timeoutMs));
        };
    }

    @Bean
    public TopicExchange orderFlowEventsExchange() {
        return new TopicExchange(MessagingTopology.EXCHANGE_EVENTS, true, false);
    }

    @Bean
    public TopicExchange orderFlowDlxExchange() {
        return new TopicExchange(MessagingTopology.EXCHANGE_DLX, true, false);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${orderflow.messaging.declare-all-queues:true}' == 'true' || '${orderflow.messaging.service-name:}' == 'order-service'")
    static class OrderSagaTopologyConfiguration {
        @Bean
        public Queue orderSagaQueue() {
            return QueueBuilder.durable(MessagingTopology.QUEUE_ORDER_SAGA)
                    .withArgument("x-dead-letter-exchange", MessagingTopology.EXCHANGE_DLX)
                    .withArgument("x-dead-letter-routing-key", MessagingTopology.DLQ_ORDER_SAGA)
                    .build();
        }

        @Bean
        public Queue orderSagaDlq() {
            return QueueBuilder.durable(MessagingTopology.DLQ_ORDER_SAGA).build();
        }

        @Bean
        public Binding bindOrderSagaInventoryReplies(Queue orderSagaQueue, TopicExchange orderFlowEventsExchange) {
            return BindingBuilder.bind(orderSagaQueue).to(orderFlowEventsExchange)
                    .with(MessagingTopology.BIND_ALL_INVENTORY_REPLIES);
        }

        @Bean
        public Binding bindOrderSagaPaymentEvents(Queue orderSagaQueue, TopicExchange orderFlowEventsExchange) {
            return BindingBuilder.bind(orderSagaQueue).to(orderFlowEventsExchange)
                    .with(MessagingTopology.BIND_ALL_PAYMENT_EVENTS);
        }

        @Bean
        public Binding bindOrderSagaIncidents(Queue orderSagaQueue, TopicExchange orderFlowEventsExchange) {
            return BindingBuilder.bind(orderSagaQueue).to(orderFlowEventsExchange)
                    .with(MessagingTopology.BIND_ALL_INCIDENTS);
        }

        @Bean
        public Binding bindOrderSagaDlq(Queue orderSagaDlq, TopicExchange orderFlowDlxExchange) {
            return BindingBuilder.bind(orderSagaDlq).to(orderFlowDlxExchange)
                    .with(MessagingTopology.DLQ_ORDER_SAGA);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${orderflow.messaging.declare-all-queues:true}' == 'true' || '${orderflow.messaging.service-name:}' == 'inventory-service'")
    static class InventoryCommandTopologyConfiguration {
        @Bean
        public Queue inventoryCommandQueue() {
            return QueueBuilder.durable(MessagingTopology.QUEUE_INVENTORY_COMMAND)
                    .withArgument("x-dead-letter-exchange", MessagingTopology.EXCHANGE_DLX)
                    .withArgument("x-dead-letter-routing-key", MessagingTopology.DLQ_INVENTORY_COMMAND)
                    .build();
        }

        @Bean
        public Queue inventoryCommandDlq() {
            return QueueBuilder.durable(MessagingTopology.DLQ_INVENTORY_COMMAND).build();
        }

        @Bean
        public Binding bindInventoryCommands(Queue inventoryCommandQueue, TopicExchange orderFlowEventsExchange) {
            return BindingBuilder.bind(inventoryCommandQueue).to(orderFlowEventsExchange)
                    .with(MessagingTopology.BIND_ALL_INVENTORY_COMMANDS);
        }

        @Bean
        public Binding bindInventoryCommandDlq(Queue inventoryCommandDlq, TopicExchange orderFlowDlxExchange) {
            return BindingBuilder.bind(inventoryCommandDlq).to(orderFlowDlxExchange)
                    .with(MessagingTopology.DLQ_INVENTORY_COMMAND);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${orderflow.messaging.declare-all-queues:true}' == 'true' || '${orderflow.messaging.service-name:}' == 'payment-service'")
    static class PaymentCommandTopologyConfiguration {
        @Bean
        public Queue paymentCommandQueue() {
            return QueueBuilder.durable(MessagingTopology.QUEUE_PAYMENT_COMMAND)
                    .withArgument("x-dead-letter-exchange", MessagingTopology.EXCHANGE_DLX)
                    .withArgument("x-dead-letter-routing-key", MessagingTopology.DLQ_PAYMENT_COMMAND)
                    .build();
        }

        @Bean
        public Queue paymentCommandDlq() {
            return QueueBuilder.durable(MessagingTopology.DLQ_PAYMENT_COMMAND).build();
        }

        @Bean
        public Binding bindPaymentCommands(Queue paymentCommandQueue, TopicExchange orderFlowEventsExchange) {
            return BindingBuilder.bind(paymentCommandQueue).to(orderFlowEventsExchange)
                    .with(MessagingTopology.BIND_ALL_PAYMENT_COMMANDS);
        }

        @Bean
        public Binding bindPaymentCommandDlq(Queue paymentCommandDlq, TopicExchange orderFlowDlxExchange) {
            return BindingBuilder.bind(paymentCommandDlq).to(orderFlowDlxExchange)
                    .with(MessagingTopology.DLQ_PAYMENT_COMMAND);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${orderflow.messaging.declare-all-queues:true}' == 'true' || '${orderflow.messaging.service-name:}' == 'notification-service'")
    static class NotificationEventTopologyConfiguration {
        @Bean
        public Queue notificationEventQueue() {
            return QueueBuilder.durable(MessagingTopology.QUEUE_NOTIFICATION_EVENT)
                    .withArgument("x-dead-letter-exchange", MessagingTopology.EXCHANGE_DLX)
                    .withArgument("x-dead-letter-routing-key", MessagingTopology.DLQ_NOTIFICATION_EVENT)
                    .build();
        }

        @Bean
        public Queue notificationEventDlq() {
            return QueueBuilder.durable(MessagingTopology.DLQ_NOTIFICATION_EVENT).build();
        }

        @Bean
        public Binding bindNotificationEvents(Queue notificationEventQueue, TopicExchange orderFlowEventsExchange) {
            return BindingBuilder.bind(notificationEventQueue).to(orderFlowEventsExchange)
                    .with(MessagingTopology.BIND_ALL_NOTIFICATIONS);
        }

        @Bean
        public Binding bindNotificationPaymentEvents(Queue notificationEventQueue, TopicExchange orderFlowEventsExchange) {
            return BindingBuilder.bind(notificationEventQueue).to(orderFlowEventsExchange)
                    .with(MessagingTopology.BIND_ALL_PAYMENT_EVENTS);
        }

        @Bean
        public Binding bindNotificationDlq(Queue notificationEventDlq, TopicExchange orderFlowDlxExchange) {
            return BindingBuilder.bind(notificationEventDlq).to(orderFlowDlxExchange)
                    .with(MessagingTopology.DLQ_NOTIFICATION_EVENT);
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setDefaultRequeueRejected(false);
        factory.setPrefetchCount(10);
        return factory;
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxEventRecorder outboxEventRecorder(
            OutboxEventRepository repository,
            ObjectMapper objectMapper,
            MessagingProperties properties
    ) {
        return new OutboxEventRecorder(repository, objectMapper, properties);
    }

    @Bean
    public SnapshotMeters outboxBacklogMeters(OutboxEventRepository repository) {
        return new SnapshotMeters("outbox", List.of(
                new Reading("orderflow.outbox.backlog", "pending", Tags.empty()),
                new Reading("orderflow.outbox.terminal", "terminal", Tags.empty())),
                () -> Map.of("pending", (double) repository.countByStatusIn(List.of(
                                OutboxStatus.PENDING, OutboxStatus.FAILED_RETRYABLE, OutboxStatus.IN_PROGRESS)),
                        "terminal", (double) repository.countByStatus(OutboxStatus.FAILED_TERMINAL)));
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxPublisherService outboxPublisherService(
            OutboxEventRepository repository,
            EntityManager entityManager,
            TransactionTemplate transactionTemplate,
            RabbitTemplate rabbitTemplate,
            MessagingProperties properties,
            ObjectProvider<MessagingFailureCallback> failureCallbackProvider,
            ObjectProvider<MeterRegistry> registry
    ) {
        rabbitTemplate.setMandatory(true);
        return new OutboxPublisherService(
                repository,
                entityManager,
                transactionTemplate,
                rabbitTemplate,
                properties,
                failureCallbackProvider.getIfAvailable(),
                registry.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public InboxMessageProcessor inboxMessageProcessor(
            InboxEventRepository inboxRepository,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            MessagingProperties properties,
            ObjectProvider<MessagingFailureCallback> failureCallbackProvider,
            ObjectProvider<MeterRegistry> registry
    ) {
        return new InboxMessageProcessor(
                inboxRepository,
                transactionTemplate,
                objectMapper,
                properties,
                failureCallbackProvider.getIfAvailable(),
                registry.getIfAvailable()
        );
    }
}
