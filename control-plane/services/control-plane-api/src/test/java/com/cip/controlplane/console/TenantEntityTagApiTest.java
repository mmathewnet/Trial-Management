package com.cip.controlplane.console;

import static com.cip.controlplane.support.TestApi.TENANTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

/**
 * {@code ETag} on tenant detail and {@code If-Match} on suspend and reactivate (spec 010 plan D8).
 *
 * <p>Spec 010, task T03: TS-010-04 (AC-010-4), TS-010-14.
 */
@Tag("acceptance")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TenantEntityTagApiTest extends KeycloakIntegrationTest {

    private static final Map<String, String> REASON = Map.of("reason", "Unpaid invoice");

    @Value("${local.server.port}")
    private int port;

    private TestApi api;
    private String admin;
    private UUID tenant;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
        admin = KeycloakTestServer.platformUserToken("pa-user");
        tenant = TestDb.seedTenant("etag-labs", "ACTIVE");
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    // ----- TS-010-04 -----

    @Test
    @DisplayName("TS-010-04 a stale ETag gets 412 and nothing changes; the current ETag succeeds and returns the new one")
    void staleEtagChangesNothing() {
        String stale = etag();
        assertThat(post(":suspend", null).statusCode()).isEqualTo(200);
        assertThat(post(":reactivate", null).statusCode()).isEqualTo(200);
        Map<String, Object> before = state();

        HttpResponse<String> refused = post(":suspend", stale);

        api.assertProblem(refused, 412, "precondition-failed");
        assertThat(state()).as("status, version, history, audit and jobs").isEqualTo(before);

        String current = etag();
        HttpResponse<String> accepted = post(":suspend", current);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        String next = accepted.headers().firstValue("ETag").orElseThrow();
        assertThat(next).isNotEqualTo(current).isEqualTo(etag());
        assertThat(api.body(accepted).get("status").asString()).isEqualTo("SUSPENDED");
    }

    // ----- TS-010-14 -----

    @Test
    @DisplayName("TS-010-14 the ETag changes with every change of the tenant, and suspend/reactivate return the new one")
    void etagFollowsChanges() {
        String first = etag();
        HttpResponse<String> suspended = post(":suspend", first);
        String second = suspended.headers().firstValue("ETag").orElseThrow();
        HttpResponse<String> reactivated = post(":reactivate", second);
        String third = reactivated.headers().firstValue("ETag").orElseThrow();

        assertThat(List.of(first, second, third)).doesNotHaveDuplicates().allMatch(t -> t.matches("\"\\d+\""));
        assertThat(etag()).isEqualTo(third);
    }

    @Test
    @DisplayName("TS-010-14 without If-Match, or with *, suspend and reactivate behave as before")
    void noCondition() {
        assertThat(post(":suspend", null).statusCode()).isEqualTo(200);
        assertThat(post(":reactivate", "*").statusCode()).isEqualTo(200);
    }

    @ParameterizedTest(name = "TS-010-14 If-Match {0} → 412")
    @ValueSource(strings = {"W/\"0\"", "abc", "\"0\", \"1\"", "0", "\"-1\""})
    @DisplayName("TS-010-14 a malformed or weak If-Match → 412 and nothing changes")
    void malformed(String ifMatch) {
        Map<String, Object> before = state();

        api.assertProblem(post(":suspend", ifMatch), 412, "precondition-failed");
        assertThat(state()).isEqualTo(before);
    }

    @Test
    @DisplayName("TS-010-14 412 is answered after authorization: Platform support still gets 403")
    void authorizationFirst() {
        api.assertProblem(api.post(TENANTS + "/" + tenant + ":suspend", KeycloakTestServer.platformUserToken("ps-user"),
                REASON, Map.of("If-Match", "\"999\"")), 403, "forbidden");
    }

    private HttpResponse<String> post(String action, String ifMatch) {
        return ifMatch == null ? api.post(TENANTS + "/" + tenant + action, admin, REASON)
                : api.post(TENANTS + "/" + tenant + action, admin, REASON, Map.of("If-Match", ifMatch));
    }

    private String etag() {
        HttpResponse<String> response = api.get(TENANTS + "/" + tenant, admin);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("ETag").orElseThrow();
    }

    private Map<String, Object> state() {
        return Map.of(
                "tenant", TestDb.rows("SELECT status, version, updated_at FROM control.tenants WHERE id = '" + tenant + "'"),
                "history", TestDb.count("control.tenant_status_history WHERE tenant_id = '" + tenant + "'"),
                "audit", TestDb.count("control.audit_events WHERE tenant_id = '" + tenant + "'"),
                "jobs", TestDb.count("control.jobs WHERE tenant_id = '" + tenant + "'"));
    }
}
