package com.orderflow.common.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Sample durable state outside the business scheduler and keep database I/O off the scrape thread. */
public final class SnapshotMeters implements MeterBinder, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SnapshotMeters.class);

    private final String source;
    private final List<Reading> readings;
    private final Supplier<Map<String, Double>> sampler;
    private final ScheduledExecutorService executor;
    private volatile Map<String, Double> snapshot;

    public SnapshotMeters(String source, List<Reading> readings, Supplier<Map<String, Double>> sampler) {
        this.source = source;
        this.readings = List.copyOf(readings);
        this.sampler = sampler;
        this.executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "metrics-" + source);
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::refresh, 10, 30, TimeUnit.SECONDS);
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("orderflow.snapshot.up", this, meters -> meters.snapshot == null ? 0 : 1)
                .tag("source", source).register(registry);
        for (Reading reading : readings) {
            Gauge.builder(reading.metric(), this, meters -> meters.read(reading.key()))
                    .tags(reading.tags()).register(registry);
        }
    }

    private void refresh() {
        try {
            snapshot = Map.copyOf(sampler.get());
        } catch (RuntimeException ex) {
            if (snapshot != null) {
                log.warn("Metrics snapshot unavailable [source={}, error={}]", source, ex.getClass().getSimpleName());
            }
            snapshot = null;
        }
    }

    private double read(String key) {
        Map<String, Double> current = snapshot;
        return current == null ? Double.NaN : current.getOrDefault(key, 0.0);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }

    public record Reading(String metric, String key, Tags tags) { }
}
