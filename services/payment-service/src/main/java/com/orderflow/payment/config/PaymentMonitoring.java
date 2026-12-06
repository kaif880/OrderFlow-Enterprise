package com.orderflow.payment.config;

import com.orderflow.common.metrics.SnapshotMeters;
import com.orderflow.common.metrics.SnapshotMeters.Reading;
import com.orderflow.payment.domain.PaymentAttemptStatus;
import com.orderflow.payment.domain.PaymentAttemptType;
import com.orderflow.payment.domain.RefundStatus;
import io.micrometer.core.instrument.Tags;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;

@Configuration(proxyBeanMethods = false)
class PaymentMonitoring {
    @Bean
    SnapshotMeters paymentOutcomeMeters(JdbcTemplate jdbc) {
        var readings = new ArrayList<Reading>();
        for (PaymentAttemptType operation : PaymentAttemptType.values()) {
            for (PaymentAttemptStatus status : PaymentAttemptStatus.values()) {
                readings.add(new Reading("orderflow.payment.attempts", operation + ":" + status,
                        Tags.of("operation", operation.name(), "status", status.name())));
            }
        }
        for (RefundStatus status : RefundStatus.values()) {
            readings.add(new Reading("orderflow.payment.compensations", "refund:" + status, Tags.of("status", status.name())));
        }
        return new SnapshotMeters("payment", readings, () -> {
            var values = new HashMap<String, Double>();
            jdbc.query("select operation_type, status, count(*) from payment_attempts group by operation_type, status", row -> {
                values.put(row.getString(1) + ":" + row.getString(2), row.getDouble(3));
            });
            jdbc.query("select status, count(*) from refunds where refund_type = 'COMPENSATION' group by status", row -> {
                values.put("refund:" + row.getString(1), row.getDouble(2));
            });
            return values;
        });
    }
}
