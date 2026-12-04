package com.orderflow.common.messaging;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Transactional idempotent inbox processor with manual RabbitMQ acknowledgements,
 * bounded retries via {@code x-orderflow-retry-count}, and Dead Letter Queue routing.
 */
public class InboxMessageProcessor {

    private static final Logger log = LoggerFactory.getLogger(InboxMessageProcessor.class);

    private final InboxEventRepository inboxRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final RabbitTemplate rabbitTemplate;
    private final MessagingProperties properties;

    public InboxMessageProcessor(
            InboxEventRepository inboxRepository,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            RabbitTemplate rabbitTemplate,
            MessagingProperties properties
    ) {
        this.inboxRepository = inboxRepository;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
    }

    public <T> void process(
            Message message,
            Channel channel,
            String consumerName,
            Class<T> payloadType,
            Consumer<OrderFlowEventEnvelope<T>> handler
    ) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String rawJson = new String(message.getBody(), StandardCharsets.UTF_8);
        int retryCount = extractRetryCount(message);

        OrderFlowEventEnvelope<T> envelope;
        try {
            JavaType javaType = objectMapper.getTypeFactory()
                    .constructParametricType(OrderFlowEventEnvelope.class, payloadType);
            envelope = objectMapper.readValue(rawJson, javaType);
        } catch (Exception parseEx) {
            log.error("Unparseable event message on consumer {}, routing to DLQ: {}", consumerName, parseEx.getMessage());
            channel.basicNack(deliveryTag, false, false);
            return;
        }

        if (envelope.correlationId() != null) {
            MDC.put(CorrelationConstants.CORRELATION_ID_MDC_KEY, envelope.correlationId());
        }
        try {
            boolean alreadyProcessed = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
                Optional<InboxEventEntity> existingOpt = inboxRepository.findByEventId(envelope.eventId());
                if (existingOpt.isPresent()) {
                    InboxEventEntity existing = existingOpt.get();
                    if (existing.getStatus() == InboxStatus.PROCESSED) {
                        return true;
                    }
                    existing.incrementAttempt();
                    inboxRepository.save(existing);
                } else {
                    try {
                        InboxEventEntity created = InboxEventEntity.start(
                                envelope.eventId(),
                                envelope.eventType(),
                                consumerName,
                                envelope.sagaId(),
                                envelope.aggregateId(),
                                envelope.correlationId(),
                                rawJson,
                                properties.getConsumerMaxRetries()
                        );
                        inboxRepository.saveAndFlush(created);
                    } catch (DataIntegrityViolationException dup) {
                        InboxEventEntity concurrent = inboxRepository.findByEventId(envelope.eventId()).orElse(null);
                        if (concurrent != null && concurrent.getStatus() == InboxStatus.PROCESSED) {
                            return true;
                        }
                    }
                }

                handler.accept(envelope);

                InboxEventEntity processed = inboxRepository.findByEventId(envelope.eventId()).orElseThrow();
                processed.markProcessed();
                inboxRepository.save(processed);
                return false;
            }));

            if (alreadyProcessed) {
                log.debug("Duplicate event ignored idempotently [eventId={}, consumer={}]", envelope.eventId(), consumerName);
            }
            channel.basicAck(deliveryTag, false);
        } catch (Exception ex) {
            handleFailure(message, channel, deliveryTag, envelope, retryCount, consumerName, rawJson, ex);
        } finally {
            MDC.remove(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        }
    }

    private <T> void handleFailure(
            Message originalMessage,
            Channel channel,
            long deliveryTag,
            OrderFlowEventEnvelope<T> envelope,
            int retryCount,
            String consumerName,
            String rawJson,
            Exception ex
    ) throws IOException {
        int maxRetries = Math.max(0, properties.getConsumerMaxRetries());
        String err = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        if (retryCount < maxRetries) {
            int nextRetry = retryCount + 1;
            log.warn("Consumer {} failed event [eventId={}, retry={}/{}]: {}",
                    consumerName, envelope.eventId(), nextRetry, maxRetries, err);
            recordFailureState(envelope, consumerName, rawJson, err, false);

            Message retryMessage = MessageBuilder.withBody(originalMessage.getBody())
                    .copyProperties(originalMessage.getMessageProperties())
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .setHeader(MessagingTopology.HEADER_RETRY_COUNT, nextRetry)
                    .build();
            String exchange = originalMessage.getMessageProperties().getReceivedExchange();
            String routingKey = originalMessage.getMessageProperties().getReceivedRoutingKey();
            rabbitTemplate.send(
                    (exchange != null && !exchange.isBlank()) ? exchange : MessagingTopology.EXCHANGE_EVENTS,
                    routingKey,
                    retryMessage
            );
            channel.basicAck(deliveryTag, false);
        } else {
            log.error("Consumer {} exhausted retries ({}/{}) for event [eventId={}]; routing to DLQ: {}",
                    consumerName, retryCount, maxRetries, envelope.eventId(), err);
            recordFailureState(envelope, consumerName, rawJson, err, true);
            channel.basicNack(deliveryTag, false, false);
        }
    }

    private <T> void recordFailureState(
            OrderFlowEventEnvelope<T> envelope,
            String consumerName,
            String rawJson,
            String error,
            boolean deadLettered
    ) {
        transactionTemplate.executeWithoutResult(status -> {
            InboxEventEntity entity = inboxRepository.findByEventId(envelope.eventId())
                    .orElseGet(() -> InboxEventEntity.start(
                            envelope.eventId(),
                            envelope.eventType(),
                            consumerName,
                            envelope.sagaId(),
                            envelope.aggregateId(),
                            envelope.correlationId(),
                            rawJson,
                            properties.getConsumerMaxRetries()
                    ));
            if (deadLettered) {
                entity.markDeadLettered(error);
            } else {
                entity.markRetryable(error);
            }
            inboxRepository.save(entity);
        });
    }

    private static int extractRetryCount(Message message) {
        Object header = message.getMessageProperties().getHeader(MessagingTopology.HEADER_RETRY_COUNT);
        if (header instanceof Number n) {
            return n.intValue();
        }
        if (header instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }
}
