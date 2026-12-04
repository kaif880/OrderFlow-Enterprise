package com.orderflow.common.messaging;

import java.util.UUID;

/**
 * Optional callback invoked by outbox/inbox reliability processors when an event
 * reaches dead-lettered or exhausted terminal failure states.
 */
@FunctionalInterface
public interface MessagingFailureCallback {

    void onFailure(
            String failureCategory,
            String severity,
            String serviceName,
            UUID sagaId,
            String aggregateId,
            String correlationId,
            UUID recordId,
            UUID eventId,
            int attemptCount,
            String error
    );
}
