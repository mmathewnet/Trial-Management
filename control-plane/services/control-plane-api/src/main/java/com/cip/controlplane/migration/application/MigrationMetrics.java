package com.cip.controlplane.migration.application;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/** Gauge {@code cp_migration_waves_paused} (plan 002 D14): the source of the "wave paused" alert. */
@Component
class MigrationMetrics {

    MigrationMetrics(MeterRegistry meters, WaveRepository waves) {
        Gauge.builder("cp.migration.waves.paused", waves, WaveRepository::pausedWaves)
                .description("Migration waves paused, waiting for an operator")
                .register(meters);
    }
}
