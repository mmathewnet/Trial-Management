package com.cip.controlplane.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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
 * Every caller against the spec 010 endpoints: {@code GET /me} for every platform token, {@code GET /jobs} for
 * holders of {@code job:read}; tenant tokens get 403 on both.
 *
 * <p>Spec 010, task T02: TS-010-13.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConsolePermissionMatrixTest extends KeycloakIntegrationTest {

    enum Endpoint { ME, JOBS }

    private static final Set<String> PLATFORM = Set.of("pa-user", "ps-user", "crm-writer", "crm-reader", "dp-service");

    @Value("${local.server.port}")
    private int port;

    private TestApi api;

    static List<Arguments> matrix() {
        List<Arguments> cases = new ArrayList<>();
        for (String caller : List.of("pa-user", "ps-user", "crm-writer", "crm-reader", "dp-service", "tenant-admin")) {
            cases.add(Arguments.of(caller, Endpoint.ME, PLATFORM.contains(caller)));
            cases.add(Arguments.of(caller, Endpoint.JOBS, caller.equals("pa-user") || caller.equals("ps-user")));
        }
        return cases;
    }

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.seedTenant("console-matrix", "ACTIVE");
        api = new TestApi(port);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    @ParameterizedTest(name = "TS-010-13 {0} on {1}: allowed={2}")
    @MethodSource("matrix")
    @DisplayName("TS-010-13 the permission matrix of the spec 010 endpoints")
    void matrix(String caller, Endpoint endpoint, boolean allowed) {
        String token = switch (caller) {
            case "pa-user", "ps-user" -> KeycloakTestServer.platformUserToken(caller);
            case "tenant-admin" -> KeycloakTestServer.tenantUserToken("console-matrix");
            default -> KeycloakTestServer.clientToken(caller);
        };
        HttpResponse<String> response = api.get(endpoint == Endpoint.ME ? "/api/v1/me" : "/api/v1/jobs", token);

        if (allowed) {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        } else {
            api.assertProblem(response, 403, "forbidden");
        }
    }
}
