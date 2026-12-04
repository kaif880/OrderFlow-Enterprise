package com.orderflow.notification.messaging;

import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.SagaEventPayloads.NotificationEventPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.common.messaging.InboxMessageProcessor;
import com.orderflow.notification.service.NotificationProcessingService;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@ConditionalOnProperty(name = "orderflow.messaging.enabled", havingValue = "true")
public class NotificationEventListener {

    private static final String CONSUMER_NAME = "notification-event-consumer";

    private final InboxMessageProcessor inboxProcessor;
    private final NotificationProcessingService processingService;

    public NotificationEventListener(
            InboxMessageProcessor inboxProcessor,
            NotificationProcessingService processingService
    ) {
        this.inboxProcessor = inboxProcessor;
        this.processingService = processingService;
    }

    @RabbitListener(queues = MessagingTopology.QUEUE_NOTIFICATION_EVENT, containerFactory = "rabbitListenerContainerFactory")
    public void onEvent(Message message, Channel channel) throws IOException {
        String eventType = message.getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_TYPE);
        if (eventType != null && eventType.startsWith("payment.")) {
            inboxProcessor.process(message, channel, CONSUMER_NAME, PaymentEventPayload.class,
                    processingService::processPaymentEventNotification);
        } else {
            inboxProcessor.process(message, channel, CONSUMER_NAME, NotificationEventPayload.class,
                    processingService::processOrderLifecycleNotification);
        }
    }
}
