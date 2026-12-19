package com.cip.controlplane.shared;

import static com.cip.controlplane.support.TestApi.TENANTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.tenant.application.TenantService;

import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Traces, metrics and log fields of the tenant operations (plan section 11, spec 008 FR-008-2/3).
 *
 * <p>Spec 001, task T16: TS-001-61.
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ObservabilityTest extends KeycloakIntegrationTest {

    @TestConfiguration
    static class SpanCapture {
        @Bean
        InMemorySpanExporter inMemorySpanExporter() {
            return InMemorySpanExporter.create();
        }
    }

    private static final AttributeKey<String> TENANT_ID = AttributeKey.stringKey("tenant_id");

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private InMemorySpanExporter spans;

    @Autowired
    private SdkTracerProvider tracerProvider;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private TenantService tenantService;

    private final JsonMapper json = JsonMapper.builder().build();
    private TestApi api;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
        spans.reset();
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    @Test
    @DisplayName("TS-001-61 create emits a trace with tenant_id, the transition metric and a JSON log line")
    void create(CapturedOutput output) {
        double before = transitions("none", "REQUESTED");

        UUID id = api.createTenant("obs-labs", "Observed Labs", "admin@obs.example");

        assertSpanFor(id);
        assertThat(transitions("none", "REQUESTED")).isEqualTo(before + 1);
        assertThat(meters.find("cp.tenant.create").timer()).isNotNull();
        assertThat(meters.find("cp.tenant.create").timer().count()).isPositive();
        assertLogLine(output, "Tenant " + id + " created", id);
    }

    @Test
    @DisplayName("TS-001-61 suspend and reactivate emit traces with tenant_id, transition metrics and JSON log lines")
    void suspendAndReactivate(CapturedOutput output) {
        UUID id = api.createTenant("obs-two", "Observed Two", "admin@obs.example");
        tenantService.markProvisioning(id);
        tenantService.markActive(id);
        String admin = KeycloakTestServer.platformUserToken("pa-user");
        double suspended = transitions("ACTIVE", "SUSPENDED");
        double reactivated = transitions("SUSPENDED", "ACTIVE");
        spans.reset();

        assertThat(api.post(TENANTS + "/" + id + ":suspend", admin, Map.of("reason", "obs")).statusCode()).isEqualTo(200);
        assertSpanFor(id);
        spans.reset();
        assertThat(api.post(TENANTS + "/" + id + ":reactivate", admin, Map.of("reason", "obs")).statusCode()).isEqualTo(200);
        assertSpanFor(id);

        assertThat(transitions("ACTIVE", "SUSPENDED")).isEqualTo(suspended + 1);
        assertThat(transitions("SUSPENDED", "ACTIVE")).isEqualTo(reactivated + 1);
        assertLogLine(output, "Tenant " + id + " changed from ACTIVE to SUSPENDED", id);
        assertLogLine(output, "Tenant " + id + " changed from SUSPENDED to ACTIVE", id);
    }

    @Test
    @DisplayName("TS-001-61 metric labels carry no tenant name, slug or email")
    void noPersonalDataInLabels() {
        api.createTenant("obs-three", "Observed Three", "admin@obs.example");

        meters.getMeters().stream()
                .filter(m -> m.getId().getName().startsWith("cp."))
                .flatMap(m -> m.getId().getTags().stream())
                .forEach(tag -> assertThat(tag.getValue()).doesNotContain("obs-three", "Observed", "@"));
    }

    private void assertSpanFor(UUID id) {
        tracerProvider.forceFlush().join(5, java.util.concurrent.TimeUnit.SECONDS);
        List<SpanData> tagged = spans.getFinishedSpanItems().stream()
                .filter(s -> id.toString().equals(s.getAttributes().get(TENANT_ID)))
                .toList();
        assertThat(tagged).as("a span tagged tenant_id=%s", id).isNotEmpty();
    }

    private double transitions(String from, String to) {
        var counter = meters.find("cp.tenant.transitions").tag("from", from).tag("to", to).counter();
        return counter == null ? 0 : counter.count();
    }

    private void assertLogLine(CapturedOutput output, String message, UUID id) {
        JsonNode line = output.getOut().lines()
                .filter(l -> l.startsWith("{") && l.contains(message))
                .map(json::readTree)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no JSON log line containing: " + message));
        assertThat(line.get("message").asString()).contains(message);
        assertThat(line.get("service").asString()).isEqualTo("control-plane-api");
        assertThat(line.get("tenant_id").asString()).isEqualTo(id.toString());
        assertThat(line.get("request_id").asString()).isNotBlank();
        assertThat(line.get("trace_id").asString()).matches("[0-9a-f]{32}");
        assertThat(line.has("level")).isTrue();
        assertThat(line.has("@timestamp")).isTrue();
    }
}
