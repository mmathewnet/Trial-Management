package com.cip.controlplane.shared;

import static com.cip.controlplane.support.TestApi.TENANTS;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Every caller against every spec 001 endpoint (plan sections 8 and 9).
 *
 * <p>Spec 001, task T16: TS-001-33.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PermissionMatrixTest extends KeycloakIntegrationTest {

    enum Endpoint { CREATE, LIST, DETAIL, HISTORY, SUSPEND, REACTIVATE, DIRECTORY }

    private static final Map<String, Set<Endpoint>> ALLOWED = Map.of(
            "pa-user", Set.of(Endpoint.CREATE, Endpoint.LIST, Endpoint.DETAIL, Endpoint.HISTORY, Endpoint.SUSPEND,
                    Endpoint.REACTIVATE),
            "ps-user", Set.of(Endpoint.LIST, Endpoint.DETAIL, Endpoint.HISTORY),
            "crm-writer", Set.of(Endpoint.CREATE),
            "crm-reader", Set.of(Endpoint.LIST, Endpoint.DETAIL, Endpoint.HISTORY),
            "dp-service", Set.of(Endpoint.DIRECTORY));

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private TenantService tenantService;

    private TestApi api;

    static List<Arguments> matrix() {
        List<Arguments> cases = new ArrayList<>();
        for (String caller : List.of("pa-user", "ps-user", "crm-writer", "crm-reader", "dp-service")) {
            for (Endpoint endpoint : Endpoint.values()) {
                cases.add(Arguments.of(caller, endpoint, ALLOWED.get(caller).contains(endpoint)));
            }
        }
        return cases;
    }

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    @ParameterizedTest(name = "TS-001-33 {0} on {1}: allowed={2}")
    @MethodSource("matrix")
    @DisplayName("TS-001-33 the permission matrix of the spec 001 endpoints")
    void matrix(String caller, Endpoint endpoint, boolean allowed) {
        String token = caller.endsWith("-user")
                ? KeycloakTestServer.platformUserToken(caller)
                : KeycloakTestServer.clientToken(caller);
        String slug = "m" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Matrix", "growth", "m@example.test")).tenantId();
        tenantService.markProvisioning(id);
        tenantService.markActive(id);
        if (endpoint == Endpoint.REACTIVATE) {
            tenantService.suspend(id, "matrix");
        }

        HttpResponse<String> response = switch (endpoint) {
            case CREATE -> api.post(TENANTS, token, Map.of("slug", slug + "n", "displayName", "New",
                    "planCode", "growth", "firstAdminEmail", "n@example.test"));
            case LIST -> api.get(TENANTS, token);
            case DETAIL -> api.get(TENANTS + "/" + id, token);
            case HISTORY -> api.get(TENANTS + "/" + id + "/history", token);
            case SUSPEND -> api.post(TENANTS + "/" + id + ":suspend", token, Map.of("reason", "matrix"));
            case REACTIVATE -> api.post(TENANTS + "/" + id + ":reactivate", token, Map.of("reason", "matrix"));
            case DIRECTORY -> api.get("/internal/v1/tenant-directory/" + slug, token);
        };

        if (allowed) {
            assertThat(response.statusCode()).as(response.body()).isIn(200, 202);
        } else {
            api.assertProblem(response, 403, "forbidden");
        }
    }
}
