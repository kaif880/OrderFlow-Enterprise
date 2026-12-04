package com.orderflow.payment.service;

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
 * Restart-safe scheduled reconciliation sweeping pending payment attempts, lost-response recoveries,
 * deferred order confirmations, and compensating refunds.
 */
@Component
@ConditionalOnProperty(prefix = "orderflow.payment", name = "reconciliation-enabled", havingValue = "true", matchIfMissing = true)
public class PaymentReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);

    private final PaymentOrchestrationService orchestrationService;
    private final ObjectProvider<DistributedJobLock> jobLockProvider;

    public PaymentReconciliationJob(PaymentOrchestrationService orchestrationService) {
        this(orchestrationService, null);
    }

    @Autowired
    public PaymentReconciliationJob(
            PaymentOrchestrationService orchestrationService,
            ObjectProvider<DistributedJobLock> jobLockProvider
    ) {
        this.orchestrationService = orchestrationService;
        this.jobLockProvider = jobLockProvider;
    }

    @Scheduled(
            initialDelayString = "${orderflow.payment.reconciliation-initial-delay-ms:12000}",
            fixedDelayString = "${orderflow.payment.reconciliation-interval-ms:30000}"
    )
    public void runReconciliation() {
        try {
            DistributedJobLock lock = jobLockProvider != null ? jobLockProvider.getIfAvailable() : null;
            if (lock != null) {
                lock.executeWithOptionalLock("payment-reconcile", Duration.ofSeconds(25),
                        orchestrationService::reconcilePendingPayments);
            } else {
                orchestrationService.reconcilePendingPayments();
            }
        } catch (Exception ex) {
            log.warn("Payment reconciliation job encountered error: {}", ex.getMessage());
        }
    }
}
