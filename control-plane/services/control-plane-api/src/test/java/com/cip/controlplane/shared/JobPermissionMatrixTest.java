package com.cip.controlplane.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

/**
 * Every caller against every spec 002 endpoint (plan 002 D12). "Allowed" means the request got past authorization
 * (any answer other than 401 or 403, for example 404 for an unknown id).
 *
 * <p>Spec 002, task T09: TS-002-35.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class JobPermissionMatrixTest extends KeycloakIntegrationTest {

    enum Endpoint { JOB_GET, JOB_RETRY, STATUS, WAVE_START, WAVE_GET, WAVE_PAUSE, WAVE_RESUME }

    private static final Set<Endpoint> READS = Set.of(Endpoint.JOB_GET, Endpoint.STATUS, Endpoint.WAVE_GET);

    @Value("${local.server.port}")
    private int port;

    private TestApi api;

    static List<Arguments> matrix() {
        List<Arguments> cases = new ArrayList<>();
        for (String caller : List.of("pa-user", "ps-user", "crm-writer", "crm-reader", "dp-service", "tenant-admin")) {
            for (Endpoint endpoint : Endpoint.values()) {
                boolean allowed = caller.equals("pa-user") || (caller.equals("ps-user") && READS.contains(endpoint));
                cases.add(Arguments.of(caller, endpoint, allowed));
            }
        }
        return cases;
    }

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.seedTenant("matrix-labs", "ACTIVE");
        api = new TestApi(port);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    @ParameterizedTest(name = "TS-002-35 {0} on {1}: allowed={2}")
    @MethodSource("matrix")
    @DisplayName("TS-002-35 the permission matrix of the spec 002 endpoints")
    void matrix(String caller, Endpoint endpoint, boolean allowed) {
        String token = switch (caller) {
            case "pa-user", "ps-user" -> KeycloakTestServer.platformUserToken(caller);
            case "tenant-admin" -> KeycloakTestServer.tenantUserToken("matrix-labs");
            default -> KeycloakTestServer.clientToken(caller);
        };
        UUID id = UUID.randomUUID();
        HttpResponse<String> response = switch (endpoint) {
            case JOB_GET -> api.get("/api/v1/jobs/" + id, token);
            case JOB_RETRY -> api.post("/api/v1/jobs/" + id + ":retry", token, "{}");
            case STATUS -> api.get("/api/v1/migrations/status", token);
            case WAVE_START -> api.post("/api/v1/migrations/waves", token, Map.of("targetVersion", 1));
            case WAVE_GET -> api.get("/api/v1/migrations/waves/" + id, token);
            case WAVE_PAUSE -> api.post("/api/v1/migrations/waves/" + id + ":pause", token, "{}");
            case WAVE_RESUME -> api.post("/api/v1/migrations/waves/" + id + ":resume", token, "{}");
        };

        if (allowed) {
            assertThat(response.statusCode()).as(response.body()).isNotIn(401, 403);
        } else {
            api.assertProblem(response, 403, "forbidden");
        }
    }
}
