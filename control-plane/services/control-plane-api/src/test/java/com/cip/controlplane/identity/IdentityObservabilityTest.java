package com.cip.controlplane.identity;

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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.MailpitTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;

/**
 * Spans and metrics of Keycloak admin calls and invites (plan 003 section 9).
 *
 * <p>Spec 003, task T09: TS-003-40.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = "cp.jobs.worker-enabled=true")
class IdentityObservabilityTest extends KeycloakIntegrationTest {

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
    private TenantService tenantService;

    @BeforeEach
    void clean() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        MailpitTestServer.deleteAll();
        spans.reset();
    }

    @AfterEach
    void drop() {
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @Test
    @DisplayName("TS-003-40 each Keycloak admin call has a span with method and path template, no realm name; call and invite counters change")
    void spansAndMetrics() {
        double invitesBefore = count("cp.identity.invites", "result", "sent");
        double createsBefore = calls("POST /admin/realms", "success");

        provision("obs-labs");
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);

        List<SpanData> keycloak = spans.getFinishedSpanItems().stream().filter(s -> s.getName().equals("identity.keycloak")).toList();
        assertThat(keycloak).isNotEmpty();
        assertThat(keycloak).extracting(s -> s.getAttributes().get(AttributeKey.stringKey("http.method")))
                .contains("POST", "PUT", "GET");
        List<String> paths = keycloak.stream().map(s -> s.getAttributes().get(AttributeKey.stringKey("path"))).toList();
        assertThat(paths).contains("/admin/realms", "/admin/realms/{realm}", "/admin/realms/{realm}/users/{id}/execute-actions-email");
        assertThat(paths).allSatisfy(p -> assertThat(p).doesNotContain("obs-labs", "?", "@"));
        keycloak.forEach(s -> s.getAttributes().forEach((key, value) ->
                assertThat(String.valueOf(value)).as(key.getKey()).doesNotContain("obs-labs", "example.test")));

        assertThat(calls("POST /admin/realms", "success")).isEqualTo(createsBefore + 1);
        assertThat(count("cp.identity.invites", "result", "sent")).isEqualTo(invitesBefore + 1);
        meters.getMeters().stream().filter(m -> m.getId().getName().startsWith("cp.identity"))
                .flatMap(m -> m.getId().getTags().stream())
                .forEach(tag -> assertThat(tag.getValue()).doesNotContain("obs-labs", "example.test"));
    }

    private double calls(String operation, String result) {
        Counter counter = meters.find("cp.identity.calls").tag("operation", operation).tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    private double count(String name, String tag, String value) {
        Counter counter = meters.find(name).tag(tag, value).counter();
        return counter == null ? 0 : counter.count();
    }

    private void provision(String slug) {
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Observed", "growth", "o@obs-labs.example.test")).tenantId();
        Instant deadline = Instant.now().plusSeconds(90);
        while (!"SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + id + "'"))) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("tenant not provisioned");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
