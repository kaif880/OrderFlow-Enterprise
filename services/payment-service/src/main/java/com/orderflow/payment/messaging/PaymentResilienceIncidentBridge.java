package com.orderflow.payment.messaging;

import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.common.contract.ResilienceDtos.InternalIncidentReportRequest;
import com.orderflow.common.messaging.RabbitIncidentPublisherCallback;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class PaymentResilienceIncidentBridge extends RabbitIncidentPublisherCallback {

    private final ObjectProvider<CircuitBreakerRegistry> circuitBreakerRegistryProvider;

    public PaymentResilienceIncidentBridge(
            ObjectProvider<OutboxEventRecorder> recorderProvider,
            PlatformTransactionManager transactionManager,
            ObjectProvider<CircuitBreakerRegistry> circuitBreakerRegistryProvider
    ) {
        super("payment-service", recorderProvider, transactionManager);
        this.circuitBreakerRegistryProvider = circuitBreakerRegistryProvider;
    }

    @PostConstruct
    void registerCircuitBreakerListeners() {
        CircuitBreakerRegistry registry = circuitBreakerRegistryProvider.getIfAvailable();
        if (registry == null) {
            return;
        }
        CircuitBreaker cb = registry.circuitBreaker("order-service");
        cb.getEventPublisher().onStateTransition(event -> {
            if (event.getStateTransition().getToState() == CircuitBreaker.State.OPEN) {
                publishIncident(new InternalIncidentReportRequest(
                        "CIRCUIT_BREAKER_OPEN",
                        "HIGH",
                        "order-service",
                        "CB_OPEN:payment-service:order-service",
                        null,
                        null,
                        null,
                        null,
                        null,
                        0,
                        "Payment->Order circuit breaker OPEN",
                        "State transition: " + event.getStateTransition()
                ));
            }
        });
    }
}
