package com.orderflow.common.contract;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MetricsScrapeAccessTest {
    @Test
    void permitsOnlyOneMatchingCredentialOnDirectReadOnlyScrape() {
        String configured = "sample-".repeat(6);
        List<String> header = List.of(configured);
        assertThat(MetricsScrapeAccess.permits("GET", "/actuator/prometheus", header, configured)).isTrue();
        assertThat(MetricsScrapeAccess.permits("HEAD", "/actuator/prometheus", header, configured)).isFalse();
        assertThat(MetricsScrapeAccess.permits("GET", "/actuator/info", header, configured)).isFalse();
        assertThat(MetricsScrapeAccess.permits("GET", "/services/auth/actuator/prometheus", header, configured)).isFalse();
        assertThat(MetricsScrapeAccess.permits("GET", "/actuator/prometheus", null, configured)).isFalse();
        assertThat(MetricsScrapeAccess.permits("GET", "/actuator/prometheus", List.of("wrong"), configured)).isFalse();
        assertThat(MetricsScrapeAccess.permits("GET", "/actuator/prometheus", List.of(configured, configured), configured)).isFalse();
        assertThat(MetricsScrapeAccess.permits("GET", "/actuator/prometheus", List.of("weak"), "weak")).isFalse();
    }
}
