package com.orderflow.inventory.messaging;

import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.common.messaging.RabbitIncidentPublisherCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class InventoryResilienceIncidentBridge extends RabbitIncidentPublisherCallback {

    public InventoryResilienceIncidentBridge(
            ObjectProvider<OutboxEventRecorder> recorderProvider,
            PlatformTransactionManager transactionManager
    ) {
        super("inventory-service", recorderProvider, transactionManager);
    }
}
