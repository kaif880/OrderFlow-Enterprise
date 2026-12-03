package com.orderflow.payment.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.payment.config.PaymentProperties;
import com.orderflow.payment.domain.SimulationScenario;
import com.orderflow.payment.provider.PaymentProviderException.FailureType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic simulated payment gateway with idempotent provider request key tracking,
 * Redis-backed restart ledger persistence (when Redis is configured), and controlled failure modes.
 */
@Component
public class SimulatedPaymentProvider implements PaymentProviderPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatedPaymentProvider.class);
    private static final String REDIS_LEDGER_PREFIX = "orderflow:payment:sim-ledger:";

    private final PaymentProperties paymentProperties;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redisTemplate;

    private final ConcurrentHashMap<String, ProviderResult> inMemoryLedger = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicInteger> lostResponseDrops = new ConcurrentHashMap<>();

    public SimulatedPaymentProvider(
            PaymentProperties paymentProperties,
            ObjectMapper objectMapper,
            @Autowired(required = false) StringRedisTemplate redisTemplate
    ) {
        this.paymentProperties = paymentProperties;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public ProviderResult authorize(
            String providerRequestKey,
            UUID orderId,
            BigDecimal amount,
            String currency,
            String paymentTokenRef,
            SimulationScenario scenario,
            int attemptNumber
    ) {
        return executeSimulatedOperation(
                providerRequestKey,
                "SIM-AUTH-",
                "AUTHORIZED",
                "APPROVED_AUTH",
                amount,
                currency,
                scenario,
                attemptNumber
        );
    }

    @Override
    public ProviderResult capture(
            String providerRequestKey,
            String providerAuthorizationRef,
            BigDecimal amount,
            String currency,
            SimulationScenario scenario,
            int attemptNumber
    ) {
        return executeSimulatedOperation(
                providerRequestKey,
                "SIM-CAP-",
                "CAPTURED",
                "CAPTURED_OK",
                amount,
                currency,
                scenario,
                attemptNumber
        );
    }

    @Override
    public ProviderResult voidAuthorization(
            String providerRequestKey,
            String providerAuthorizationRef,
            String reason
    ) {
        Optional<ProviderResult> existing = lookupTransaction(providerRequestKey);
        if (existing.isPresent()) {
            ProviderResult prev = existing.get();
            return new ProviderResult(
                    prev.providerTransactionRef(), prev.responseCode(), prev.settledState(),
                    prev.settledAmount(), prev.currency(), prev.settledAt(), true
            );
        }
        applySimulatedLatency();
        ProviderResult result = new ProviderResult(
                "SIM-VOID-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(),
                "VOIDED_OK",
                "VOIDED",
                BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                "USD",
                Instant.now(),
                false
        );
        saveToLedger(providerRequestKey, result);
        return result;
    }

    @Override
    public ProviderResult refund(
            String providerRequestKey,
            String providerCaptureRef,
            BigDecimal amount,
            String currency,
            SimulationScenario scenario,
            int attemptNumber
    ) {
        return executeSimulatedOperation(
                providerRequestKey,
                "SIM-REF-",
                "REFUNDED",
                "REFUNDED_OK",
                amount,
                currency,
                scenario,
                attemptNumber
        );
    }

    @Override
    public Optional<ProviderResult> lookupTransaction(String providerRequestKey) {
        ProviderResult local = inMemoryLedger.get(providerRequestKey);
        if (local != null) {
            return Optional.of(local);
        }
        if (redisTemplate != null) {
            try {
                String json = redisTemplate.opsForValue().get(REDIS_LEDGER_PREFIX + providerRequestKey);
                if (json != null && !json.isBlank()) {
                    ProviderResult cached = objectMapper.readValue(json, ProviderResult.class);
                    inMemoryLedger.putIfAbsent(providerRequestKey, cached);
                    return Optional.of(cached);
                }
            } catch (Exception ex) {
                log.debug("Redis simulated provider ledger lookup skipped: {}", ex.getMessage());
            }
        }
        return Optional.empty();
    }

    @Override
    public void clearLedger() {
        inMemoryLedger.clear();
        lostResponseDrops.clear();
    }

    private ProviderResult executeSimulatedOperation(
            String providerRequestKey,
            String refPrefix,
            String settledState,
            String okResponseCode,
            BigDecimal amount,
            String currency,
            SimulationScenario requestedScenario,
            int attemptNumber
    ) {
        Optional<ProviderResult> alreadySettled = lookupTransaction(providerRequestKey);
        if (alreadySettled.isPresent()) {
            ProviderResult prev = alreadySettled.get();
            return new ProviderResult(
                    prev.providerTransactionRef(),
                    prev.responseCode(),
                    prev.settledState(),
                    prev.settledAmount(),
                    prev.currency(),
                    prev.settledAt(),
                    true
            );
        }

        SimulationScenario effective = requestedScenario != null ? requestedScenario : SimulationScenario.SUCCESS;
        applySimulatedLatency();

        switch (effective) {
            case INSUFFICIENT_FUNDS -> throw new PaymentProviderException(
                    FailureType.TERMINAL_INSUFFICIENT_FUNDS,
                    "Simulated gateway decline: insufficient funds for requested transaction"
            );
            case DECLINED -> throw new PaymentProviderException(
                    FailureType.TERMINAL_DECLINED,
                    "Simulated gateway decline: payment instrument rejected by issuer"
            );
            case TIMEOUT -> throw new PaymentProviderException(
                    FailureType.TRANSIENT_TIMEOUT,
                    "Simulated payment gateway read timeout while processing request"
            );
            case TEMPORARY_FAILURE -> {
                int failThreshold = Math.max(1, paymentProperties.getSimulation().getTemporaryFailureCount());
                if (attemptNumber <= failThreshold) {
                    throw new PaymentProviderException(
                            FailureType.TRANSIENT_PROVIDER_FAILURE,
                            "Simulated temporary provider 503 outage on attempt " + attemptNumber
                    );
                }
            }
            case LOST_RESPONSE -> {
                ProviderResult committed = new ProviderResult(
                        refPrefix + UUID.randomUUID().toString().substring(0, 12).toUpperCase(),
                        okResponseCode,
                        settledState,
                        amount.setScale(4, RoundingMode.HALF_UP),
                        currency,
                        Instant.now(),
                        false
                );
                saveToLedger(providerRequestKey, committed);
                int drops = lostResponseDrops.computeIfAbsent(providerRequestKey, k -> new AtomicInteger(0)).incrementAndGet();
                if (drops == 1) {
                    throw new PaymentProviderException(
                            FailureType.LOST_RESPONSE_UNCERTAIN,
                            "Simulated lost HTTP response after provider settled transaction [key=" + providerRequestKey + "]"
                    );
                }
                return committed;
            }
            case SUCCESS, DUPLICATE_REQUEST -> {
                // Handled below via idempotent commit
            }
        }

        ProviderResult result = new ProviderResult(
                refPrefix + UUID.randomUUID().toString().substring(0, 12).toUpperCase(),
                okResponseCode,
                settledState,
                amount.setScale(4, RoundingMode.HALF_UP),
                currency,
                Instant.now(),
                false
        );
        saveToLedger(providerRequestKey, result);
        return result;
    }

    private void saveToLedger(String providerRequestKey, ProviderResult result) {
        inMemoryLedger.putIfAbsent(providerRequestKey, result);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().setIfAbsent(
                        REDIS_LEDGER_PREFIX + providerRequestKey,
                        objectMapper.writeValueAsString(result),
                        Duration.ofHours(24)
                );
            } catch (Exception ex) {
                log.debug("Redis simulated provider ledger write skipped: {}", ex.getMessage());
            }
        }
    }

    private void applySimulatedLatency() {
        long ms = paymentProperties.getSimulation().getSimulatedLatencyMs();
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(Math.min(ms, 250));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
