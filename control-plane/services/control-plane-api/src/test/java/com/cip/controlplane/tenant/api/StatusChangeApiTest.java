package com.cip.controlplane.tenant.api;

import static com.cip.controlplane.support.TestApi.TENANTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Suspend, reactivate and the internal status changes for spec 002 (FR-001-3, -5, -6, -7; plan section 6).
 *
 * <p>Spec 001, task T12: TS-001-05, TS-001-07, TS-001-22, TS-001-26.
 */
@Tag("acceptance")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StatusChangeApiTest extends KeycloakIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private TenantService tenantService;

    private TestApi api;
    private String admin;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
        admin = KeycloakTestServer.platformUserToken("pa-user");
    }

    @AfterEach
    void tearDown() {
        api.close();
        MDC.clear();
    }

    // ----- suspend / reactivate -----

    @Test
    @DisplayName("T12 suspending an ACTIVE tenant returns 200 with the tenant now SUSPENDED")
    void suspend() {
        UUID id = givenTenant("ACTIVE");

        HttpResponse<String> response = api.post(TENANTS + "/" + id + ":suspend", admin, Map.of("reason", "Unpaid invoice"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(api.body(response).get("status").asString()).isEqualTo("SUSPENDED");
        assertThat(api.body(response).get("id").asString()).isEqualTo(id.toString());
        assertThat(status(id)).isEqualTo("SUSPENDED");
        Map<String, Object> last = TestDb.rows("SELECT * FROM control.tenant_status_history WHERE tenant_id = '" + id
                + "' ORDER BY id DESC LIMIT 1").get(0);
        assertThat(last).containsEntry("from_status", "ACTIVE").containsEntry("to_status", "SUSPENDED")
                .containsEntry("reason", "Unpaid invoice");
        assertThat((String) last.get("actor")).startsWith("user:");
        assertThat(TestDb.count("control.jobs WHERE tenant_id = '" + id + "' AND type <> 'PROVISION'"))
                .as("read-only suspension starts no job").isZero();
    }

    @Test
    @DisplayName("T12 reactivating a SUSPENDED tenant returns 200 with the tenant ACTIVE again")
    void reactivate() {
        UUID id = givenTenant("SUSPENDED");

        HttpResponse<String> response = api.post(TENANTS + "/" + id + ":reactivate", admin, Map.of("reason", "Paid"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(api.body(response).get("status").asString()).isEqualTo("ACTIVE");
        assertThat(status(id)).isEqualTo("ACTIVE");
    }

    @ParameterizedTest(name = "T12 reason \"{0}\" returns 422")
    @ValueSource(strings = {"", "   "})
    @DisplayName("T12 a blank reason returns 422 and changes nothing")
    void blankReason(String reason) {
        UUID id = givenTenant("ACTIVE");

        api.assertProblem(api.post(TENANTS + "/" + id + ":suspend", admin, Map.of("reason", reason)), 422, "validation-error");
        assertThat(status(id)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("T12 a missing or too long reason returns 422")
    void missingOrLongReason() {
        UUID id = givenTenant("ACTIVE");

        api.assertProblem(api.post(TENANTS + "/" + id + ":suspend", admin, Map.of()), 422, "validation-error");
        api.assertProblem(api.post(TENANTS + "/" + id + ":suspend", admin, Map.of("reason", "x".repeat(501))),
                422, "validation-error");
        assertThat(status(id)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("T12 suspending an unknown or malformed id returns 404")
    void unknownTenant() {
        api.assertProblem(api.post(TENANTS + "/" + UUID.randomUUID() + ":suspend", admin, Map.of("reason", "x")), 404, "not-found");
        api.assertProblem(api.post(TENANTS + "/not-a-uuid:suspend", admin, Map.of("reason", "x")), 404, "not-found");
    }

    @Test
    @DisplayName("T12 Platform support cannot suspend or reactivate")
    void supportCannotChangeStatus() {
        UUID id = givenTenant("ACTIVE");
        String support = KeycloakTestServer.platformUserToken("ps-user");

        api.assertProblem(api.post(TENANTS + "/" + id + ":suspend", support, Map.of("reason", "x")), 403, "forbidden");
        api.assertProblem(api.post(TENANTS + "/" + id + ":reactivate", support, Map.of("reason", "x")), 403, "forbidden");
        assertThat(status(id)).isEqualTo("ACTIVE");
    }

    // ----- TS-001-05 -----

    @ParameterizedTest(name = "TS-001-05 {1} a {0} tenant returns 409")
    @CsvSource({
            "REQUESTED, suspend", "PROVISIONING, suspend", "FAILED, suspend", "SUSPENDED, suspend",
            "REQUESTED, reactivate", "PROVISIONING, reactivate", "FAILED, reactivate", "ACTIVE, reactivate"})
    @DisplayName("TS-001-05 every disallowed transition returns 409, changes nothing and is audited as DENIED")
    void disallowedTransition(String from, String action) {
        UUID id = givenTenant(from);
        long history = TestDb.count("control.tenant_status_history");
        long jobs = TestDb.count("control.jobs");

        HttpResponse<String> response = api.post(TENANTS + "/" + id + ":" + action, admin, Map.of("reason", "test"));

        api.assertProblem(response, 409, "invalid-transition");
        assertThat(api.body(response).get("currentStatus").asString()).isEqualTo(from);
        assertThat(status(id)).isEqualTo(from);
        assertThat(TestDb.count("control.tenant_status_history")).isEqualTo(history);
        assertThat(TestDb.count("control.jobs")).isEqualTo(jobs);
        List<Map<String, Object>> denied = TestDb.rows(
                "SELECT * FROM control.audit_events WHERE result = 'DENIED' AND tenant_id = '" + id + "'");
        assertThat(denied).hasSize(1);
        assertThat(denied.get(0)).containsEntry("action", "tenant." + action);
    }

    @Test
    @DisplayName("TS-001-05 a disallowed internal transition is refused the same way")
    void disallowedInternalTransition() {
        UUID id = givenTenant("REQUESTED");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tenantService.markActive(id))
                .hasMessageContaining("invalid-transition");
        assertThat(status(id)).isEqualTo("REQUESTED");
        assertThat(TestDb.count("control.audit_events WHERE result = 'DENIED'")).isEqualTo(1);
    }

    // ----- TS-001-07 -----

    @Test
    @DisplayName("TS-001-07 every status change appears in the history and in the audit log")
    void everyChangeIsRecorded() {
        MDC.put("request_id", "walk-1");
        UUID id = tenantService.create(new CreateTenantCommand("acme-labs", "Acme Labs", "growth", "a@acme.example")).tenantId();
        tenantService.markProvisioning(id);
        tenantService.markFailed(id, "Schema step failed");
        tenantService.markProvisioning(id);
        tenantService.markActive(id);
        MDC.clear();
        assertThat(api.post(TENANTS + "/" + id + ":suspend", admin, Map.of("reason", "Unpaid")).statusCode()).isEqualTo(200);
        assertThat(api.post(TENANTS + "/" + id + ":reactivate", admin, Map.of("reason", "Paid")).statusCode()).isEqualTo(200);

        List<Map<String, Object>> history = TestDb.rows("SELECT * FROM control.tenant_status_history WHERE tenant_id = '"
                + id + "' ORDER BY id");
        assertThat(history).extracting(r -> r.get("from_status") + ">" + r.get("to_status")).containsExactly(
                "null>REQUESTED", "REQUESTED>PROVISIONING", "PROVISIONING>FAILED", "FAILED>PROVISIONING",
                "PROVISIONING>ACTIVE", "ACTIVE>SUSPENDED", "SUSPENDED>ACTIVE");
        assertThat(history).allSatisfy(r -> {
            assertThat(r.get("actor")).isNotNull();
            assertThat(r.get("at")).isNotNull();
            assertThat(r.get("request_id")).isNotNull();
        });
        assertThat(history.get(2).get("reason")).isEqualTo("Schema step failed");
        assertThat(history.get(5).get("reason")).isEqualTo("Unpaid");
        assertThat(history.get(6).get("reason")).isEqualTo("Paid");

        List<Map<String, Object>> audit = TestDb.rows("SELECT * FROM control.audit_events WHERE tenant_id = '" + id
                + "' ORDER BY occurred_at, action");
        assertThat(audit).hasSize(7);
        assertThat(audit).extracting(r -> r.get("action")).containsExactlyInAnyOrder("tenant.create",
                "tenant.provision", "tenant.fail", "tenant.provision", "tenant.activate", "tenant.suspend",
                "tenant.reactivate");
        assertThat(audit).allSatisfy(r -> {
            assertThat(r.get("actor")).isNotNull();
            assertThat(r.get("target")).isEqualTo("tenant/" + id);
            assertThat(r.get("occurred_at")).isNotNull();
            assertThat(r.get("request_id")).isNotNull();
            assertThat(r.get("after")).isNotNull();
            assertThat(r.get("result")).isEqualTo("SUCCESS");
        });
        assertThat(audit).filteredOn(r -> !"tenant.create".equals(r.get("action")))
                .allSatisfy(r -> assertThat(r.get("before")).isNotNull());
    }

    // ----- TS-001-22 -----

    @Test
    @DisplayName("TS-001-22 if the audit insert fails, the status change and history row roll back")
    void auditFailureRollsBack() {
        UUID id = givenTenant("ACTIVE");
        long history = TestDb.count("control.tenant_status_history");
        TestDb.execute("REVOKE INSERT ON control.audit_events FROM cp_app");
        try {
            HttpResponse<String> response = api.post(TENANTS + "/" + id + ":suspend", admin, Map.of("reason", "x"));

            api.assertProblem(response, 500, "internal-error");
        } finally {
            TestDb.execute("GRANT INSERT ON control.audit_events TO cp_app");
        }
        assertThat(status(id)).isEqualTo("ACTIVE");
        assertThat(TestDb.count("control.tenant_status_history")).isEqualTo(history);
    }

    // ----- TS-001-26 -----

    @Test
    @DisplayName("TS-001-26 concurrent suspend and reactivate are serialised; the final state matches the history")
    void concurrentSuspendAndReactivate() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 5; round++) {
                UUID id = givenTenant("ACTIVE");
                CountDownLatch start = new CountDownLatch(1);
                Future<HttpResponse<String>> suspend = pool.submit(() -> {
                    start.await();
                    return api.post(TENANTS + "/" + id + ":suspend", admin, Map.of("reason", "race"));
                });
                Future<HttpResponse<String>> reactivate = pool.submit(() -> {
                    start.await();
                    return api.post(TENANTS + "/" + id + ":reactivate", admin, Map.of("reason", "race"));
                });
                start.countDown();
                int s = suspend.get().statusCode();
                int r = reactivate.get().statusCode();

                assertThat(s).isEqualTo(200);
                assertThat(r).isIn(200, 409);
                List<Map<String, Object>> rows = TestDb.rows("SELECT to_status FROM control.tenant_status_history "
                        + "WHERE tenant_id = '" + id + "' AND reason = 'race' ORDER BY id");
                assertThat(rows).hasSize(r == 200 ? 2 : 1);
                assertThat(status(id)).isEqualTo(rows.get(rows.size() - 1).get("to_status"));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ----- helpers -----

    /** A tenant in the given status, driven there through the application service (test spec section 2). */
    private UUID givenTenant(String status) {
        String slug = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Tenant", "growth", "a@example.test")).tenantId();
        switch (status) {
            case "REQUESTED" -> { }
            case "PROVISIONING" -> tenantService.markProvisioning(id);
            case "FAILED" -> {
                tenantService.markProvisioning(id);
                tenantService.markFailed(id, "test failure");
            }
            case "ACTIVE" -> {
                tenantService.markProvisioning(id);
                tenantService.markActive(id);
            }
            case "SUSPENDED" -> {
                tenantService.markProvisioning(id);
                tenantService.markActive(id);
                tenantService.suspend(id, "test suspension");
            }
            default -> throw new IllegalArgumentException(status);
        }
        return id;
    }

    private static String status(UUID id) {
        return (String) TestDb.rows("SELECT status FROM control.tenants WHERE id = '" + id + "'").get(0).get("status");
    }
}
