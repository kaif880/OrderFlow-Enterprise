package com.orderflow.payment.provider;

import com.orderflow.payment.domain.SimulationScenario;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PaymentProviderPort {

    ProviderResult authorize(
            String providerRequestKey,
            UUID orderId,
            BigDecimal amount,
            String currency,
            String paymentTokenRef,
            SimulationScenario scenario,
            int attemptNumber
    );

    ProviderResult capture(
            String providerRequestKey,
            String providerAuthorizationRef,
            BigDecimal amount,
            String currency,
            SimulationScenario scenario,
            int attemptNumber
    );

    ProviderResult voidAuthorization(
            String providerRequestKey,
            String providerAuthorizationRef,
            String reason
    );

    ProviderResult refund(
            String providerRequestKey,
            String providerCaptureRef,
            BigDecimal amount,
            String currency,
            SimulationScenario scenario,
            int attemptNumber
    );

    Optional<ProviderResult> lookupTransaction(String providerRequestKey);

    void clearLedger();

    record ProviderResult(
            String providerTransactionRef,
            String responseCode,
            String settledState,
            BigDecimal settledAmount,
            String currency,
            Instant settledAt,
            boolean duplicateReplay
    ) {
    }
}
