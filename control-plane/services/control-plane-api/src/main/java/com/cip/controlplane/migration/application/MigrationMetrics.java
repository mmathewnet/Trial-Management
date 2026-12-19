package com.cip.controlplane.migration.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;

/**
 * Migration metrics (plan 002 section 9, D14): {@code cp_migration_waves_paused} (source of the "wave paused" alert)
 * and {@code cp_tenant_schema_versions{version}} (tenants per schema version, refreshed every 30 s).
 */
@Component
public class MigrationMetrics {

    private final WaveRepository waves;
    private final MultiGauge versions;

    MigrationMetrics(MeterRegistry meters, WaveRepository waves) {
        this.waves = waves;
        Gauge.builder("cp.migration.waves.paused", waves, WaveRepository::pausedWaves)
                .description("Migration waves paused, waiting for an operator")
                .register(meters);
        this.versions = MultiGauge.builder("cp.tenant.schema.versions")
                .description("Tenants per schema version")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${cp.migration.metrics-interval:30s}")
    public void refresh() {
        versions.register(waves.versionCounts().entrySet().stream()
                .map(e -> MultiGauge.Row.of(Tags.of("version", String.valueOf(e.getKey())), e.getValue()))
                .toList(), true);
    }
}
