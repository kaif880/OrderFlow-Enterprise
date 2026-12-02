package com.orderflow.common.web;

import com.orderflow.common.contract.CorrelationConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Propagates or generates {@code X-Correlation-Id} and populates logging MDC for every HTTP request.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    private final String serviceId;

    public CorrelationIdFilter(String serviceId) {
        this.serviceId = serviceId;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String incoming = request.getHeader(CorrelationConstants.CORRELATION_ID_HEADER);
        String correlationId = StringUtils.hasText(incoming) ? incoming.trim() : UUID.randomUUID().toString();

        MDC.put(CorrelationConstants.CORRELATION_ID_MDC_KEY, correlationId);
        MDC.put(CorrelationConstants.SERVICE_NAME_MDC_KEY, serviceId);
        request.setAttribute(CorrelationConstants.CORRELATION_ID_MDC_KEY, correlationId);
        response.setHeader(CorrelationConstants.CORRELATION_ID_HEADER, correlationId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(CorrelationConstants.CORRELATION_ID_MDC_KEY);
            MDC.remove(CorrelationConstants.SERVICE_NAME_MDC_KEY);
        }
    }
}
