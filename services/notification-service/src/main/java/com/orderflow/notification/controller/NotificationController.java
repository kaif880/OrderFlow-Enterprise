package com.orderflow.notification.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.notification.domain.NotificationType;
import com.orderflow.notification.dto.NotificationDtos.NotificationDetailResponse;
import com.orderflow.notification.dto.NotificationDtos.NotificationItemResponse;
import com.orderflow.notification.dto.NotificationDtos.NotificationSummaryResponse;
import com.orderflow.notification.service.NotificationProcessingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/notifications")
@Tag(name = "Notifications", description = "Event-driven in-app & simulated email notifications and delivery history")
public class NotificationController {

    private final NotificationProcessingService processingService;
    private final ApiResponseFactory responseFactory;

    public NotificationController(NotificationProcessingService processingService, ApiResponseFactory responseFactory) {
        this.processingService = processingService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'INVENTORY_MANAGER', 'VIEWER')")
    @Operation(summary = "Get notification delivery and unread summary metrics")
    public ApiResponse<NotificationSummaryResponse> getSummary(HttpServletRequest request) {
        return responseFactory.ok(processingService.getSummary(), request);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'INVENTORY_MANAGER', 'VIEWER')")
    @Operation(summary = "List event-driven notifications with pagination and optional type filter")
    public ApiResponse<PageResponse<NotificationItemResponse>> listNotifications(
            @RequestParam(required = false) NotificationType type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request
    ) {
        return responseFactory.ok(processingService.listNotifications(type, page, size), request);
    }

    @GetMapping("/{notificationId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'INVENTORY_MANAGER', 'VIEWER')")
    @Operation(summary = "Get notification detail and simulated delivery attempts")
    public ApiResponse<NotificationDetailResponse> getNotification(
            @PathVariable UUID notificationId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(processingService.getDetail(notificationId), request);
    }

    @PostMapping("/{notificationId}/read")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'INVENTORY_MANAGER', 'VIEWER')")
    @Operation(summary = "Mark an in-app notification as read")
    public ApiResponse<NotificationItemResponse> markRead(
            @PathVariable UUID notificationId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(processingService.markAsRead(notificationId), request);
    }
}
