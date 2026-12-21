package com.cip.controlplane.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

import tools.jackson.databind.JsonNode;

/**
 * {@code GET /api/v1/me} (spec 010 plan D6): who the caller is and what it may do, for the console.
 *
 * <p>Spec 010, task T02: TS-010-11.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MeApiTest extends KeycloakIntegrationTest {

    private static final String ME = "/api/v1/me";

    @Value("${local.server.port}")
    private int port;

    private TestApi api;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    @Test
    @DisplayName("TS-010-11 Platform admin: subject, name, role platform-admin and exactly its permissions")
    void platformAdmin() {
        JsonNode me = api.body(ok(KeycloakTestServer.platformUserToken("pa-user")));

        assertThat(me.get("subject").asString()).isNotBlank();
        assertThat(me.get("name").asString()).isEqualTo("Test pa-user");
        assertThat(me.get("clientId").isNull()).isTrue();
        assertThat(strings(me.get("roles"))).containsExactly("platform-admin");
        assertThat(strings(me.get("permissions"))).containsExactlyInAnyOrder("self:read", "tenant:create", "tenant:read",
                "tenant:suspend", "tenant:reactivate", "job:read", "job:retry", "migration:read", "migration:write",
                "identity:read", "identity:manage");
    }

    @Test
    @DisplayName("TS-010-11 Platform support: role platform-support and only read permissions")
    void platformSupport() {
        JsonNode me = api.body(ok(KeycloakTestServer.platformUserToken("ps-user")));

        assertThat(strings(me.get("roles"))).containsExactly("platform-support");
        assertThat(strings(me.get("permissions"))).containsExactlyInAnyOrder("self:read", "tenant:read", "job:read",
                "migration:read", "identity:read");
    }

    @Test
    @DisplayName("TS-010-11 a machine client: its client id, no name, its scopes' permissions")
    void machineClient() {
        JsonNode me = api.body(ok(KeycloakTestServer.clientToken("crm-writer")));

        assertThat(me.get("name").isNull()).isTrue();
        assertThat(me.get("clientId").asString()).isEqualTo("crm-writer");
        assertThat(strings(me.get("roles"))).isEmpty();
        assertThat(strings(me.get("permissions"))).containsExactlyInAnyOrder("self:read", "tenant:create");
    }

    @Test
    @DisplayName("TS-010-11 a tenant-realm token gets 403; no token gets 401")
    void refused() {
        TestDb.seedTenant("me-labs", "ACTIVE");
        api.assertProblem(api.get(ME, KeycloakTestServer.tenantUserToken("me-labs")), 403, "forbidden");
        api.assertProblem(api.get(ME, null), 401, "unauthenticated");
    }

    @Test
    @DisplayName("TS-010-11 every permission code the API knows is a code /me can return")
    void codesAreKnown() {
        List<String> known = new ArrayList<>();
        for (Permission p : Permission.values()) {
            known.add(p.code());
        }
        assertThat(known).containsAll(strings(api.body(ok(KeycloakTestServer.platformUserToken("pa-user"))).get("permissions")));
    }

    private HttpResponse<String> ok(String token) {
        HttpResponse<String> response = api.get(ME, token);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response;
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }
}
