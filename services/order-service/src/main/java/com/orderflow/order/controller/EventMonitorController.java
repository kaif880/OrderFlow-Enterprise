package com.orderflow.order.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.dto.EventMonitorDtos.EventMonitorSummaryResponse;
import com.orderflow.order.dto.EventMonitorDtos.InboxEventItem;
import com.orderflow.order.dto.EventMonitorDtos.OutboxEventItem;
import com.orderflow.order.dto.EventMonitorDtos.ReplayActionResponse;
import com.orderflow.order.dto.EventMonitorDtos.ReplayEventRequest;
import com.orderflow.order.dto.EventMonitorDtos.SagaDetailResponse;
import com.orderflow.order.dto.EventMonitorDtos.SagaSummaryItem;
import com.orderflow.order.service.EventMonitorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/events")
@Tag(name = "Event Monitor & Saga Operations", description = "Distributed Saga instances, outbox/inbox observability, DLQ visibility, and audited manual replay")
public class EventMonitorController {

    private final EventMonitorService monitorService;
    private final ApiResponseFactory responseFactory;

    public EventMonitorController(EventMonitorService monitorService, ApiResponseFactory responseFactory) {
        this.monitorService = monitorService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Get real-time Saga, Outbox, Inbox DLQ, and Compensation metrics")
    public ApiResponse<EventMonitorSummaryResponse> getSummary(HttpServletRequest request) {
        return responseFactory.ok(monitorService.getSummary(), request);
    }

    @GetMapping("/sagas")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "List persistent Saga execution instances")
    public ApiResponse<PageResponse<SagaSummaryItem>> listSagas(
            @RequestParam(required = false) SagaExecutionStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request
    ) {
        return responseFactory.ok(monitorService.listSagas(status, page, size), request);
    }

    @GetMapping("/sagas/{sagaId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Get full Saga details including steps, state timeline, compensations, outbox & inbox events")
    public ApiResponse<SagaDetailResponse> getSagaDetail(
            @PathVariable UUID sagaId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(monitorService.getSagaDetail(sagaId), request);
    }

    @GetMapping("/outbox")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "List transactional outbox events and retry status")
    public ApiResponse<PageResponse<OutboxEventItem>> listOutbox(
            @RequestParam(required = false) OutboxStatus status,
            @RequestParam(defaultValue = "false") boolean pendingOrFailedOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request
    ) {
        return responseFactory.ok(monitorService.listOutbox(status, pendingOrFailedOnly, page, size), request);
    }

    @GetMapping("/dlq")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "List dead-lettered and retryable failed inbox events")
    public ApiResponse<PageResponse<InboxEventItem>> listDlq(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request
    ) {
        return responseFactory.ok(monitorService.listDeadLetterAndFailedInbox(page, size), request);
    }

    @PostMapping("/outbox/{outboxId}/replay")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Authorized audited replay of a failed/pending outbox event")
    public ApiResponse<ReplayActionResponse> replayOutbox(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID outboxId,
            @Valid @RequestBody ReplayEventRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                monitorService.replayOutboxEvent(outboxId, body.reason(), OrderSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/dlq/{inboxId}/replay")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Authorized audited replay of a dead-lettered consumer event")
    public ApiResponse<ReplayActionResponse> replayDlq(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID inboxId,
            @Valid @RequestBody ReplayEventRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                monitorService.replayDeadLetterInboxEvent(inboxId, body.reason(), OrderSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }
}
