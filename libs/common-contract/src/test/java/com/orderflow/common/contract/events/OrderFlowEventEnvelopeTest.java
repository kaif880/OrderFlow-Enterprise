package com.orderflow.common.contract.events;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderFlowEventEnvelopeTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void envelopeSerializesAndPreservesMetadata() throws Exception {
        UUID sagaId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        var payload = new SagaEventPayloads.PaymentEventPayload(
                sagaId,
                orderId,
                "ORD-20261203-0001",
                paymentId,
                "PAY-20261203-0001",
                "CAPTURED",
                new BigDecimal("125.00"),
                new BigDecimal("125.00"),
                BigDecimal.ZERO,
                "USD",
                "SIM-CAP-001",
                null,
                null,
                false,
                "user-1",
                "fin@orderflow.local"
        );

        OrderFlowEventEnvelope<SagaEventPayloads.PaymentEventPayload> envelope = OrderFlowEventEnvelope.of(
                EventTypes.PAYMENT_CAPTURED,
                "corr-123",
                "cause-456",
                sagaId,
                orderId.toString(),
                "payment-service",
                payload
        );

        String json = mapper.writeValueAsString(envelope);
        EventSensitiveDataGuard.assertSafePayload(json);

        OrderFlowEventEnvelope<SagaEventPayloads.PaymentEventPayload> decoded = mapper.readValue(
                json,
                new TypeReference<>() {
                }
        );

        assertThat(decoded.eventId()).isEqualTo(envelope.eventId());
        assertThat(decoded.eventType()).isEqualTo(EventTypes.PAYMENT_CAPTURED);
        assertThat(decoded.schemaVersion()).isEqualTo(EventTypes.SCHEMA_VERSION_V1);
        assertThat(decoded.correlationId()).isEqualTo("corr-123");
        assertThat(decoded.causationId()).isEqualTo("cause-456");
        assertThat(decoded.sagaId()).isEqualTo(sagaId);
        assertThat(decoded.aggregateId()).isEqualTo(orderId.toString());
        assertThat(decoded.producer()).isEqualTo("payment-service");
        assertThat(decoded.payload().capturedAmount()).isEqualByComparingTo("125.00");
    }

    @Test
    void sensitiveDataGuardRejectsSecretsTokensAndCardNumbers() {
        assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload("{\"password\":\"secret123\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload("{\"token\":\"Bearer eyJhbGciOi.payload.sig\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload("{\"ref\":\"4111-1111-1111-1111\"}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
