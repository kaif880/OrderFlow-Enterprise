package com.orderflow.common.contract;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/** Scope the optional machine credential to direct, read-only metrics requests. */
public final class MetricsScrapeAccess {
    public static final String HEADER = "X-OrderFlow-Metrics-Key";

    private MetricsScrapeAccess() { }

    public static boolean permits(String method, String path, List<String> values, String configuredKey) {
        return configuredKey != null && configuredKey.length() >= 32
                && "GET".equals(method) && "/actuator/prometheus".equals(path)
                && values != null && values.size() == 1
                && MessageDigest.isEqual(configuredKey.getBytes(StandardCharsets.UTF_8),
                        values.getFirst().getBytes(StandardCharsets.UTF_8));
    }
}
