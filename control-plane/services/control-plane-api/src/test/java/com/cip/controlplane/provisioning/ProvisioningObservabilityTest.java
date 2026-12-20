package com.cip.controlplane.provisioning;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import com.cip.controlplane.migration.application.MigrationMetrics;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;

/**
 * Spans and metrics of a provisioning job (plan 002 section 9, D14).
 *
 * <p>Spec 002, task T09: TS-002-40, TS-002-41.
 */
// Closed after the class: its job worker / orchestrator must not keep running during other tests.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = "cp.jobs.worker-enabled=true")
class ProvisioningObservabilityTest extends KeycloakIntegrationTest {

    @TestConfiguration
    static class SpanCapture {
        @Bean
        InMemorySpanExporter inMemorySpanExporter() {
            return InMemorySpanExporter.create();
        }
    }

    @Autowired
    private InMemorySpanExporter spans;

    @Autowired
    private SdkTracerProvider tracerProvider;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private MigrationMetrics migrationMetrics;

    @Autowired
    private TenantService tenantService;

    @BeforeEach
    void clean() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        spans.reset();
    }

    @AfterEach
    void dropTenants() {
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @Test
    @DisplayName("TS-002-40 a provisioning job emits one span per job and per step; the job stores its trace id")
    void spans() {
        UUID tenant = provision("span-labs");
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
        UUID job = (UUID) TestDb.value("SELECT id FROM control.jobs WHERE tenant_id = '" + tenant + "'");

        // Filter by tenant: a span of an earlier test's job can be exported after the reset.
        List<SpanData> jobSpans = spans.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("job PROVISION"))
                .filter(s -> tenant.toString().equals(s.getAttributes().get(AttributeKey.stringKey("tenant_id"))))
                .toList();
        assertThat(jobSpans).hasSize(1);
        SpanData jobSpan = jobSpans.get(0);
        assertThat(jobSpan.getAttributes().get(AttributeKey.stringKey("job_id"))).isEqualTo(job.toString());
        assertThat(jobSpan.getAttributes().get(AttributeKey.stringKey("tenant_id"))).isEqualTo(tenant.toString());
        assertThat(jobSpan.getAttributes().get(AttributeKey.stringKey("job_type"))).isEqualTo("PROVISION");
        assertThat(TestDb.value("SELECT trace_id FROM control.jobs WHERE id = '" + job + "'")).isEqualTo(jobSpan.getTraceId());

        List<String> stepSpans = spans.getFinishedSpanItems().stream()
                .filter(s -> s.getName().startsWith("job step ") && s.getTraceId().equals(jobSpan.getTraceId()))
                .map(s -> s.getAttributes().get(AttributeKey.stringKey("step")))
                .toList();
        assertThat(stepSpans).containsExactlyInAnyOrder("validate", "create-schema", "create-role", "migrate-schema",
                "reference-data", "identity", "activate");
    }

    @Test
    @DisplayName("TS-002-41 job and schema-version metrics change; no slug or name in any label")
    void metrics() {
        double before = count("SUCCEEDED");

        provision("metric-labs");
        migrationMetrics.refresh();

        assertThat(count("SUCCEEDED")).isEqualTo(before + 1);
        assertThat(meters.find("cp.job.attempts").tag("type", "PROVISION").summary().count()).isPositive();
        assertThat(meters.find("cp.job.duration").tag("type", "PROVISION").timer().count()).isPositive();
        assertThat(meters.find("cp.tenant.schema.versions").tag("version", "1").gauge().value()).isEqualTo(1.0);
        meters.getMeters().stream().filter(m -> m.getId().getName().startsWith("cp."))
                .flatMap(m -> m.getId().getTags().stream())
                .forEach(tag -> assertThat(tag.getValue()).doesNotContain("metric-labs", "tenant_metric"));
    }

    private double count(String result) {
        var counter = meters.find("cp.jobs").tag("type", "PROVISION").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    private UUID provision(String slug) {
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Observed", "growth", "o@example.test")).tenantId();
        Instant deadline = Instant.now().plusSeconds(60);
        // The job (and its span) ends after the tenant is ACTIVE: the invite is sent last.
        while (!"SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + id + "'"))) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("tenant not ACTIVE");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return id;
    }
}
