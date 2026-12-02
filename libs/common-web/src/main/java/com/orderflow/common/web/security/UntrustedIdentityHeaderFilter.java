package com.orderflow.common.web.security;

import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.SecurityConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Strips untrusted client-supplied identity headers from downstream requests so direct calls
 * cannot spoof user IDs, emails, or roles.
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class UntrustedIdentityHeaderFilter extends OncePerRequestFilter {

    private static final Set<String> BLOCKED_HEADERS;

    static {
        Set<String> blocked = new HashSet<>();
        for (String h : SecurityConstants.UNTRUSTED_IDENTITY_HEADERS) {
            blocked.add(h.toLowerCase(Locale.ROOT));
        }
        BLOCKED_HEADERS = Collections.unmodifiableSet(blocked);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        HttpServletRequest sanitized = new HttpServletRequestWrapper(request) {
            @Override
            public String getHeader(String name) {
                if (name != null && BLOCKED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                    return null;
                }
                return super.getHeader(name);
            }

            @Override
            public Enumeration<String> getHeaders(String name) {
                if (name != null && BLOCKED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                    return Collections.emptyEnumeration();
                }
                return super.getHeaders(name);
            }

            @Override
            public Enumeration<String> getHeaderNames() {
                List<String> names = Collections.list(super.getHeaderNames()).stream()
                        .filter(n -> !BLOCKED_HEADERS.contains(n.toLowerCase(Locale.ROOT)))
                        .toList();
                return Collections.enumeration(names);
            }
        };

        // Ensure correlation ID attribute remains intact across wrapped request
        Object corr = request.getAttribute(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        if (corr != null) {
            sanitized.setAttribute(CorrelationConstants.CORRELATION_ID_MDC_KEY, corr);
        }
        filterChain.doFilter(sanitized, response);
    }
}
