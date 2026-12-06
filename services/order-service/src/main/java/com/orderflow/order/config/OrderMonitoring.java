package com.orderflow.order.config;

import com.orderflow.common.metrics.SnapshotMeters;
import com.orderflow.common.metrics.SnapshotMeters.Reading;
import com.orderflow.order.domain.IncidentSeverity;
import com.orderflow.order.domain.SagaExecutionStatus;
import io.micrometer.core.instrument.Tags;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;

@Configuration(proxyBeanMethods = false)
class OrderMonitoring {
    @Bean
    SnapshotMeters orderRecoveryMeters(JdbcTemplate jdbc, OrderProperties properties) {
        var readings = new ArrayList<Reading>();
        for (SagaExecutionStatus status : SagaExecutionStatus.values()) {
            readings.add(new Reading("orderflow.saga.workflows", "saga:" + status, Tags.of("status", status.name())));
        }
        for (IncidentSeverity severity : IncidentSeverity.values()) {
            readings.add(new Reading("orderflow.incidents.active", "incidents:" + severity, Tags.of("severity", severity.name())));
        }
        readings.add(new Reading("orderflow.saga.stuck", "stuck", Tags.empty()));

        return new SnapshotMeters("recovery", readings, () -> {
            var values = new HashMap<String, Double>();
            jdbc.query("select status, count(*) from saga_instances group by status", row -> {
                values.put("saga:" + row.getString(1), row.getDouble(2));
            });
            jdbc.query("""
                    select severity, count(*) from incidents
                    where status in ('OPEN', 'ACKNOWLEDGED') group by severity
                    """, row -> {
                values.put("incidents:" + row.getString(1), row.getDouble(2));
            });
            // Normal customer payment waits and terminal orders are excluded, just as in recovery.
            values.put("stuck", jdbc.queryForObject("""
                    select count(*) from saga_instances s join orders o on o.id = s.order_id
                    where (s.status in ('STARTED', 'IN_PROGRESS', 'COMPENSATING') and s.updated_at < ?
                           or s.status = 'MANUAL_INTERVENTION_REQUIRED')
                      and o.status not in ('AWAITING_PAYMENT', 'PAYMENT_AUTHORIZED', 'PAYMENT_FAILED',
                          'CONFIRMED', 'CANCELLED', 'EXPIRED')
                    """, Double.class, Timestamp.from(
                    Instant.now().minusSeconds(Math.max(15, properties.getStuckSagaThresholdSeconds())))));
            return values;
        });
    }
}
