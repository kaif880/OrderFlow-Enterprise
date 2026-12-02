package com.orderflow.gateway.filter;

import com.orderflow.common.contract.SecurityConstants;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Strips untrusted client-supplied identity headers at the API Gateway edge before authentication or routing.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class UntrustedIdentityHeaderWebFilter implements WebFilter {

    private static final Set<String> BLOCKED_HEADERS = buildBlockedHeaderSet();

    private static Set<String> buildBlockedHeaderSet() {
        Set<String> set = new HashSet<>();
        for (String h : SecurityConstants.UNTRUSTED_IDENTITY_HEADERS) {
            set.add(h.toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(set);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest sanitizedRequest = exchange.getRequest().mutate()
                .headers(headers -> {
                    for (String headerName : Set.copyOf(headers.keySet())) {
                        if (BLOCKED_HEADERS.contains(headerName.toLowerCase(Locale.ROOT))) {
                            headers.remove(headerName);
                        }
                    }
                })
                .build();
        return chain.filter(exchange.mutate().request(sanitizedRequest).build());
    }
}
