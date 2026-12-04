package com.orderflow.order.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.order.domain.IncidentFailureCategory;
import com.orderflow.order.domain.IncidentSeverity;
import com.orderflow.order.domain.IncidentStatus;
import com.orderflow.order.dto.IncidentDtos.IncidentAcknowledgeRequest;
import com.orderflow.order.dto.IncidentDtos.IncidentActionItem;
import com.orderflow.order.dto.IncidentDtos.IncidentDetailResponse;
import com.orderflow.order.dto.IncidentDtos.IncidentItem;
import com.orderflow.order.dto.IncidentDtos.IncidentNoteRequest;
import com.orderflow.order.dto.IncidentDtos.IncidentRecoverRequest;
import com.orderflow.order.dto.IncidentDtos.IncidentRecoverResponse;
import com.orderflow.order.dto.IncidentDtos.IncidentResolveRequest;
import com.orderflow.order.dto.IncidentDtos.IncidentSummaryResponse;
import com.orderflow.order.service.IncidentManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.MDC;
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
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/incidents")
@Tag(name = "Incident Management & Recovery", description = "Persistent operational incidents, deduplication, operator notes, and audited guarded recovery actions")
public class IncidentController {

    private final IncidentManagementService incidentService;
    private final ApiResponseFactory responseFactory;

    public IncidentController(IncidentManagementService incidentService, ApiResponseFactory responseFactory) {
        this.incidentService = incidentService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER')")
    @Operation(summary = "Get active and historical incident metrics")
    public ApiResponse<IncidentSummaryResponse> getSummary(HttpServletRequest request) {
        return responseFactory.ok(incidentService.getSummary(), request);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER')")
    @Operation(summary = "List operational incidents with filters")
    public ApiResponse<PageResponse<IncidentItem>> listIncidents(
            @RequestParam(required = false) IncidentStatus status,
            @RequestParam(required = false) IncidentSeverity severity,
            @RequestParam(required = false) IncidentFailureCategory category,
            @RequestParam(required = false) String affectedService,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                incidentService.listIncidents(status, severity, category, affectedService, page, size),
                request
        );
    }

    @GetMapping("/{incidentId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER')")
    @Operation(summary = "Get incident detail and audit action timeline")
    public ApiResponse<IncidentDetailResponse> getDetail(
            @PathVariable UUID incidentId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(incidentService.getDetail(incidentId), request);
    }

    @PostMapping("/{incidentId}/acknowledge")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER')")
    @Operation(summary = "Acknowledge an open operational incident")
    public ApiResponse<IncidentItem> acknowledge(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId,
            @Valid @RequestBody(required = false) IncidentAcknowledgeRequest body,
            HttpServletRequest request
    ) {
        String notes = body != null ? body.notes() : null;
        return responseFactory.ok(
                incidentService.acknowledge(
                        incidentId, notes, OrderSecurityActorExtractor.fromJwt(jwt),
                        MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
                ),
                request
        );
    }

    @PostMapping("/{incidentId}/notes")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER')")
    @Operation(summary = "Append an operator investigation note to an incident")
    public ApiResponse<IncidentActionItem> addNote(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId,
            @Valid @RequestBody IncidentNoteRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                incidentService.addNote(
                        incidentId, body.note(), OrderSecurityActorExtractor.fromJwt(jwt),
                        MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
                ),
                request
        );
    }

    @PostMapping("/{incidentId}/recover")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Execute a guarded, audited recovery action (replay outbox, replay DLQ, retry compensation)")
    public ApiResponse<IncidentRecoverResponse> recover(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId,
            @Valid @RequestBody IncidentRecoverRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                incidentService.executeRecovery(
                        incidentId, body, OrderSecurityActorExtractor.fromJwt(jwt),
                        MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
                ),
                request
        );
    }

    @PostMapping("/{incidentId}/resolve")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER')")
    @Operation(summary = "Resolve an incident with operator summary")
    public ApiResponse<IncidentItem> resolve(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId,
            @Valid @RequestBody IncidentResolveRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                incidentService.resolve(
                        incidentId, body.resolutionSummary(), OrderSecurityActorExtractor.fromJwt(jwt),
                        MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY)
                ),
                request
        );
    }
}
