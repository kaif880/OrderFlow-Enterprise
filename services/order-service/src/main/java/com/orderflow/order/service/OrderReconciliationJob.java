package com.orderflow.order.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Restart-safe scheduled reconciliation job recovering in-flight/retryable operation intents,
 * unfinished cancellation compensations, and expired reservations.
 */
@Component
@ConditionalOnProperty(prefix = "orderflow.order", name = "reconciliation-enabled", havingValue = "true", matchIfMissing = true)
public class OrderReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(OrderReconciliationJob.class);

    private final OrderOrchestrationService orchestrationService;

    public OrderReconciliationJob(OrderOrchestrationService orchestrationService) {
        this.orchestrationService = orchestrationService;
    }

    @Scheduled(
            initialDelayString = "${orderflow.order.reconciliation-initial-delay-ms:10000}",
            fixedDelayString = "${orderflow.order.reconciliation-interval-ms:30000}"
    )
    public void runReconciliation() {
        try {
            orchestrationService.reconcilePendingAndExpiredOrders();
        } catch (Exception ex) {
            log.warn("Order reconciliation job encountered error: {}", ex.getMessage());
        }
    }
}
