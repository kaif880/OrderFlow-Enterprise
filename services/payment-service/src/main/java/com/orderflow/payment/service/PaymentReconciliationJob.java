package com.orderflow.payment.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Restart-safe scheduled reconciliation sweeping pending payment attempts, lost-response recoveries,
 * deferred order confirmations, and compensating refunds.
 */
@Component
@ConditionalOnProperty(prefix = "orderflow.payment", name = "reconciliation-enabled", havingValue = "true", matchIfMissing = true)
public class PaymentReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);

    private final PaymentOrchestrationService orchestrationService;

    public PaymentReconciliationJob(PaymentOrchestrationService orchestrationService) {
        this.orchestrationService = orchestrationService;
    }

    @Scheduled(
            initialDelayString = "${orderflow.payment.reconciliation-initial-delay-ms:12000}",
            fixedDelayString = "${orderflow.payment.reconciliation-interval-ms:30000}"
    )
    public void runReconciliation() {
        try {
            orchestrationService.reconcilePendingPayments();
        } catch (Exception ex) {
            log.warn("Payment reconciliation job encountered error: {}", ex.getMessage());
        }
    }
}
