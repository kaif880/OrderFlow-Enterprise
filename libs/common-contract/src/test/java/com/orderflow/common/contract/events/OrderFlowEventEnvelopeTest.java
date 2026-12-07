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
        assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload("{\"ref\":\"5555 5555 5555 4444\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        // Luhn-valid 202-prefixed card PAN (no broad '202' prefix exemption!) must still be rejected
        assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload("{\"notes\":\"Card 2020-0000-0000-0002\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        // Even inside an identifier field, an un-stamped Luhn PAN inside providerTransactionRef is rejected
        assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload("{\"providerTransactionRef\":\"SIM-CAP-4111111111111111\"}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void eventCredentialsAreRejectedWithoutEchoingTheirValues() {
        for (String json : new String[]{
                "{\"nested\":[{\"refresh_token\":\"test-marker\"}]}",
                "{\"payload\":{\"accessToken\":\"test-marker\"}}",
                "{\"reason\":\"eyJhbGciOiJSUzI1NiJ9.fixturePayload.fixtureSignature\"}"}) {
            assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload(json))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("test-marker")
                    .hasMessageNotContaining("fixtureSignature");
        }
    }

    @Test
    void sensitiveDataGuardAllowsLegitimateSchemaStampedIdentifiersAndUuids() {
        String safeJson = """
                {
                  "eventId": "12345678-1234-4321-8123-123456789012",
                  "sagaId": "99999999-8888-4777-8666-555544443333",
                  "eventType": "inventory.reservation.completed",
                  "schemaVersion": 1,
                  "timestamp": "2026-12-04T15:30:00.123456Z",
                  "payload": {
                    "orderNumber": "ORD-20261204-12345672",
                    "reason": "Reservation for order ORD-20261204-12345672",
                    "items": [{"expiresAt": 1796398200.123456789}]
                  }
                }
                """;
        EventSensitiveDataGuard.assertSafePayload(safeJson);
    }

    @Test
    void sensitiveDataGuardChecksUnknownPathsMalformedReferencesAndDecodedCredentials() {
        for (String json : new String[] {
                "{\"occurredAt\":\"20261204145423\"}",
                "{\"correlationId\":\"corr-20261204145423-ab12\"}",
                "{\"orderNumber\":\"ORD-20261204-12345672\"}",
                "{\"payload\":{\"orderNumber\":\"ORD-20260230-12345672\"},\"eventType\":\"payment.captured\",\"schemaVersion\":1}",
                "{\"payload\":{\"items\":[{\"expiresAt\":20261204145423}]},\"eventType\":\"inventory.reservation.completed\",\"schemaVersion\":1}",
                "{\"pa\\u0073sword\":{}}",
                "{\"note\":\"-----BEG\\u0049N EC PRIVATE KEY-----\"}",
                "{\"note\":\"Be\\u0061rer abc.def.ghi\"}"
        }) {
            assertThatThrownBy(() -> EventSensitiveDataGuard.assertSafePayload(json))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
