package com.orderflow.order.service;

import com.orderflow.common.resilience.DistributedJobLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Restart-safe scheduled reconciliation job recovering in-flight/retryable operation intents,
 * unfinished cancellation compensations, and expired reservations.
 */
@Component
@ConditionalOnProperty(prefix = "orderflow.order", name = "reconciliation-enabled", havingValue = "true", matchIfMissing = true)
public class OrderReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(OrderReconciliationJob.class);

    private final OrderOrchestrationService orchestrationService;
    private final ObjectProvider<DistributedJobLock> jobLockProvider;

    public OrderReconciliationJob(OrderOrchestrationService orchestrationService) {
        this(orchestrationService, null);
    }

    @Autowired
    public OrderReconciliationJob(
            OrderOrchestrationService orchestrationService,
            ObjectProvider<DistributedJobLock> jobLockProvider
    ) {
        this.orchestrationService = orchestrationService;
        this.jobLockProvider = jobLockProvider;
    }

    @Scheduled(
            initialDelayString = "${orderflow.order.reconciliation-initial-delay-ms:10000}",
            fixedDelayString = "${orderflow.order.reconciliation-interval-ms:30000}"
    )
    public void runReconciliation() {
        try {
            DistributedJobLock lock = jobLockProvider != null ? jobLockProvider.getIfAvailable() : null;
            if (lock != null) {
                lock.executeWithOptionalLock("order-reconcile", Duration.ofSeconds(25),
                        orchestrationService::reconcilePendingAndExpiredOrders);
            } else {
                orchestrationService.reconcilePendingAndExpiredOrders();
            }
        } catch (Exception ex) {
            log.warn("Order reconciliation job encountered error: {}", ex.getMessage());
        }
    }
}
