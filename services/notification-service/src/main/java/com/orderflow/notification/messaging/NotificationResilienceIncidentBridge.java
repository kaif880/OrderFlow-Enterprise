package com.orderflow.notification.messaging;

import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.common.messaging.RabbitIncidentPublisherCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class NotificationResilienceIncidentBridge extends RabbitIncidentPublisherCallback {

    public NotificationResilienceIncidentBridge(
            ObjectProvider<OutboxEventRecorder> recorderProvider,
            PlatformTransactionManager transactionManager
    ) {
        super("notification-service", recorderProvider, transactionManager);
    }
}
