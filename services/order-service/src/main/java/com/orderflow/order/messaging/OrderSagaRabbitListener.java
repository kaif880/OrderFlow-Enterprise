package com.orderflow.order.messaging;

import com.orderflow.common.contract.ResilienceDtos.InternalIncidentReportRequest;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryReplyPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.common.messaging.InboxMessageProcessor;
import com.orderflow.order.service.OrderSagaCoordinator;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@ConditionalOnProperty(name = "orderflow.messaging.enabled", havingValue = "true")
public class OrderSagaRabbitListener {

    private static final String CONSUMER_NAME = "order-saga-consumer";

    private final InboxMessageProcessor inboxProcessor;
    private final OrderSagaCoordinator sagaCoordinator;
    private final ObjectProvider<IncidentMessagingBridge> incidentBridgeProvider;

    public OrderSagaRabbitListener(InboxMessageProcessor inboxProcessor, OrderSagaCoordinator sagaCoordinator) {
        this(inboxProcessor, sagaCoordinator, null);
    }

    @Autowired
    public OrderSagaRabbitListener(
            InboxMessageProcessor inboxProcessor,
            OrderSagaCoordinator sagaCoordinator,
            ObjectProvider<IncidentMessagingBridge> incidentBridgeProvider
    ) {
        this.inboxProcessor = inboxProcessor;
        this.sagaCoordinator = sagaCoordinator;
        this.incidentBridgeProvider = incidentBridgeProvider;
    }

    @RabbitListener(queues = MessagingTopology.QUEUE_ORDER_SAGA, containerFactory = "rabbitListenerContainerFactory")
    public void onMessage(Message message, Channel channel) throws IOException {
        String eventType = message.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE);
        if (EventTypes.SYSTEM_INCIDENT_REPORTED.equals(eventType)) {
            inboxProcessor.process(message, channel, CONSUMER_NAME, InternalIncidentReportRequest.class, envelope -> {
                IncidentMessagingBridge bridge = incidentBridgeProvider != null ? incidentBridgeProvider.getIfAvailable() : null;
                if (bridge != null) {
                    bridge.onIncidentEvent(envelope);
                }
            });
        } else if (eventType != null && eventType.startsWith("inventory.")) {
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
