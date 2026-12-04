package com.orderflow.payment.messaging;

import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentCommandPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.common.messaging.InboxMessageProcessor;
import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.payment.dto.PaymentDtos.ActorContext;
import com.orderflow.payment.dto.PaymentDtos.CompensatePaymentRequest;
import com.orderflow.payment.service.PaymentOrchestrationService;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;

@Component
@ConditionalOnProperty(name = "orderflow.messaging.enabled", havingValue = "true")
public class PaymentCommandListener {

    private static final String CONSUMER_NAME = "payment-command-consumer";

    private final InboxMessageProcessor inboxProcessor;
    private final PaymentOrchestrationService orchestrationService;
    private final OutboxEventRecorder outboxRecorder;
    private final TransactionTemplate requiresNewTx;

    public PaymentCommandListener(
            InboxMessageProcessor inboxProcessor,
            PaymentOrchestrationService orchestrationService,
            OutboxEventRecorder outboxRecorder,
            PlatformTransactionManager transactionManager
    ) {
        this.inboxProcessor = inboxProcessor;
        this.orchestrationService = orchestrationService;
        this.outboxRecorder = outboxRecorder;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @RabbitListener(queues = MessagingTopology.QUEUE_PAYMENT_COMMAND, containerFactory = "rabbitListenerContainerFactory")
    public void onCommand(Message message, Channel channel) throws IOException {
        inboxProcessor.process(message, channel, CONSUMER_NAME, PaymentCommandPayload.class, envelope -> {
            PaymentCommandPayload cmd = envelope.payload();
            switch (envelope.eventType()) {
                case EventTypes.ORDER_REFUND_PAYMENT_REQUESTED -> {
                    try {
                        requiresNewTx.executeWithoutResult(status -> orchestrationService.compensatePaymentInternal(
                                cmd.paymentId(),
                                new CompensatePaymentRequest(cmd.reason(), cmd.expiredDuringConfirmation())
                        ));
                    } catch (Exception ex) {
                        OrderFlowEventEnvelope<PaymentEventPayload> failEnv = outboxRecorder.newEnvelope(
                                EventTypes.PAYMENT_REFUND_FAILED,
                                envelope.correlationId(),
                                envelope.eventId().toString(),
                                envelope.sagaId(),
                                cmd.orderId().toString(),
                                new PaymentEventPayload(
                                        cmd.sagaId(), cmd.orderId(), cmd.orderNumber(), cmd.paymentId(),
                                        "PAY-ERR", "REFUND_FAILED", cmd.amount(), null, BigDecimal.ZERO,
                                        cmd.currency(), null, "REFUND_FAILED", ex.getMessage(),
                                        cmd.compensation(), cmd.actorUserId(), cmd.actorEmail()
                                )
                        );
                        outboxRecorder.record(MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_PAY_EVENT_REFUND_FAILED, "PAYMENT", failEnv);
                    }
                }
                case EventTypes.ORDER_VOID_PAYMENT_REQUESTED -> {
                    orchestrationService.voidPayment(
                            cmd.paymentId(),
                            cmd.reason(),
                            new ActorContext(
                                    cmd.actorUserId() != null ? cmd.actorUserId() : "ORDER_SAGA",
                                    cmd.actorEmail() != null ? cmd.actorEmail() : "order-saga@orderflow.local"
                            )
                    );
                }
                default -> {
                    // Ignore unknown command types cleanly
                }
            }
        });
    }
}
