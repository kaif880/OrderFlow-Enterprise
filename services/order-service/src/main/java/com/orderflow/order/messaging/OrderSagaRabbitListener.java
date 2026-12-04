package com.orderflow.order.messaging;

import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryReplyPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.common.messaging.InboxMessageProcessor;
import com.orderflow.order.service.OrderSagaCoordinator;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@ConditionalOnProperty(name = "orderflow.messaging.enabled", havingValue = "true")
public class OrderSagaRabbitListener {

    private static final String CONSUMER_NAME = "order-saga-consumer";

    private final InboxMessageProcessor inboxProcessor;
    private final OrderSagaCoordinator sagaCoordinator;

    public OrderSagaRabbitListener(InboxMessageProcessor inboxProcessor, OrderSagaCoordinator sagaCoordinator) {
        this.inboxProcessor = inboxProcessor;
        this.sagaCoordinator = sagaCoordinator;
    }

    @RabbitListener(queues = MessagingTopology.QUEUE_ORDER_SAGA, containerFactory = "rabbitListenerContainerFactory")
    public void onMessage(Message message, Channel channel) throws IOException {
        String eventType = message.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE);
        if (eventType != null && eventType.startsWith("inventory.")) {
            inboxProcessor.process(message, channel, CONSUMER_NAME, InventoryReplyPayload.class, envelope -> {
                switch (envelope.eventType()) {
                    case EventTypes.INVENTORY_RESERVATION_COMPLETED ->
                            sagaCoordinator.handleInventoryReservationCompleted(envelope);
                    case EventTypes.INVENTORY_RESERVATION_REJECTED ->
                            sagaCoordinator.handleInventoryReservationRejected(envelope);
                    case EventTypes.INVENTORY_CONFIRMATION_COMPLETED ->
                            sagaCoordinator.handleInventoryConfirmationCompleted(envelope);
                    case EventTypes.INVENTORY_CONFIRMATION_FAILED ->
                            sagaCoordinator.handleInventoryConfirmationFailed(envelope);
                    case EventTypes.INVENTORY_RESERVATION_RELEASED ->
                            sagaCoordinator.handleInventoryReservationReleased(envelope);
                    default -> {
                        // no-op for informational reply types
                    }
                }
            });
        } else {
            inboxProcessor.process(message, channel, CONSUMER_NAME, PaymentEventPayload.class,
                    sagaCoordinator::handlePaymentEvent);
        }
    }
}
