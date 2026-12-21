package com.cip.controlplane.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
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
 * Every caller against every spec 003 endpoint (plan 003 D12): Platform admin everything, Platform support the
 * identity status only, machine clients and tenant tokens nothing (identity status is for operators only, decided
 * 20 Dec 2026). "Allowed" means the request got past authorization (any answer other than 401 or 403).
 *
 * <p>Spec 003, task T09: TS-003-37.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdentityPermissionMatrixTest extends KeycloakIntegrationTest {

    enum Endpoint { STATUS, REPAIR, RESET_CREDENTIALS }

    @Value("${local.server.port}")
    private int port;

    private TestApi api;
    private UUID tenant;

    static List<Arguments> matrix() {
        List<Arguments> cases = new ArrayList<>();
        for (String caller : List.of("pa-user", "ps-user", "crm-writer", "crm-reader", "dp-service", "tenant-admin")) {
            for (Endpoint endpoint : Endpoint.values()) {
                boolean allowed = caller.equals("pa-user") || (caller.equals("ps-user") && endpoint == Endpoint.STATUS);
                cases.add(Arguments.of(caller, endpoint, allowed));
            }
        }
        return cases;
    }

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        tenant = TestDb.seedTenant("ident-matrix", "ACTIVE");
        api = new TestApi(port);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    @ParameterizedTest(name = "TS-003-37 {0} on {1}: allowed={2}")
    @MethodSource("matrix")
    @DisplayName("TS-003-37 the permission matrix of the spec 003 endpoints")
    void matrix(String caller, Endpoint endpoint, boolean allowed) {
        String token = switch (caller) {
            case "pa-user", "ps-user" -> KeycloakTestServer.platformUserToken(caller);
            case "tenant-admin" -> KeycloakTestServer.tenantUserToken("ident-matrix");
            default -> KeycloakTestServer.clientToken(caller);
        };
        String base = "/api/v1/tenants/" + tenant;
        HttpResponse<String> response = switch (endpoint) {
            case STATUS -> api.get(base + "/identity", token);
            case REPAIR -> api.post(base + "/identity:repair", token, "{}");
            case RESET_CREDENTIALS -> api.post(base + "/users/" + UUID.randomUUID() + ":reset-credentials", token, "{}");
        };

        if (allowed) {
            assertThat(response.statusCode()).as(response.body()).isNotIn(401, 403);
        } else {
            api.assertProblem(response, 403, "forbidden");
        }
    }
}
