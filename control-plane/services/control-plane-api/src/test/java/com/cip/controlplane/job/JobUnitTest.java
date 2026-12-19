package com.cip.controlplane.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import com.cip.controlplane.job.application.ErrorRedactor;
import com.cip.controlplane.job.application.JobsProperties;
import com.cip.controlplane.job.domain.RetryPolicy;

/**
 * Retry policy, production settings and error redaction (plan 002 D7, D8, D13).
 *
 * <p>Spec 002, task T04: TS-002-21, TS-002-24 (part).
 */
class JobUnitTest {

    @Test
    @DisplayName("TS-002-21 production settings: 3 retries at 2 s, 8 s, 30 s with 20 % jitter; lease 60 s, heartbeat 15 s; 5 parallel jobs")
    void productionSettings() {
        JobsProperties defaults = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("cp.jobs", JobsProperties.class);

        assertThat(defaults.workerEnabled()).isTrue();
        assertThat(defaults.backoff()).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(8), Duration.ofSeconds(30));
        assertThat(defaults.jitter()).isEqualTo(0.2);
        assertThat(defaults.lease()).isEqualTo(Duration.ofSeconds(60));
        assertThat(defaults.heartbeat()).isEqualTo(Duration.ofSeconds(15));
        assertThat(defaults.parallelism()).isEqualTo(5);
        assertThat(new RetryPolicy(defaults.backoff(), defaults.jitter()).maxAttempts()).isEqualTo(4);
    }

    @Test
    @DisplayName("002-T04 retry delays stay within the jitter around the backoff")
    void delays() {
        RetryPolicy policy = new RetryPolicy(List.of(Duration.ofSeconds(2), Duration.ofSeconds(8), Duration.ofSeconds(30)), 0.2);
        Random random = new Random(42);
        for (int i = 0; i < 200; i++) {
            assertThat(policy.delayBefore(2, random)).isBetween(Duration.ofMillis(1600), Duration.ofMillis(2400));
            assertThat(policy.delayBefore(4, random)).isBetween(Duration.ofSeconds(24), Duration.ofSeconds(36));
        }
        assertThatThrownBy(() -> policy.delayBefore(1, random)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.delayBefore(5, random)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("TS-002-24 (part) a stored error has type, SQLSTATE, first line, placeholders, at most 2,000 characters")
    void redaction() {
        SQLException sql = new SQLException("relation \"tenant_acme_labs.study\" does not exist\n  Position: 15", "42P01");
        RuntimeException error = new IllegalStateException("wrapper", sql);

        String summary = ErrorRedactor.summary(error, List.of("tenant_acme_labs", "tenant_acme_labs_rw"));

        assertThat(summary).isEqualTo("SQLException [SQLSTATE 42P01]: relation \"<schema>.study\" does not exist");
        assertThat(ErrorRedactor.summary(new IllegalStateException("x".repeat(5000)), List.of())).hasSize(2000);
        assertThat(ErrorRedactor.fullTrace(error, List.of("tenant_acme_labs"))).doesNotContain("tenant_acme_labs")
                .contains("<schema>");
    }
}
