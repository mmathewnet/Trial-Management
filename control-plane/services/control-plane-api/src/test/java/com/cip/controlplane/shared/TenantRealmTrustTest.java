package com.cip.controlplane.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;

/**
 * Tenant realms are trusted only for tenants that are ACTIVE or SUSPENDED (spec 003 FR-003-4, plan D7). A token from
 * any other tenant realm on our Keycloak is unauthenticated (401), not merely forbidden.
 *
 * <p>Spec 003, task T06: TS-003-31.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TenantRealmTrustTest extends KeycloakIntegrationTest {

    /** A Platform API endpoint: a trusted tenant-realm token is authenticated but has no permission (403). */
    private static final String PLATFORM_API = "/api/v1/tenants";

    @Value("${local.server.port}")
    private int port;

    private HttpClient http;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        http = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() {
        http.close();
    }

    @ParameterizedTest(name = "TS-003-31 tenant {0} → {1}")
    @CsvSource({
        "ACTIVE, 403",
        "SUSPENDED, 403",
        "REQUESTED, 401",
        "PROVISIONING, 401",
        "FAILED, 401",
        "NONE, 401"
    })
    @DisplayName("TS-003-31 a tenant realm's token authenticates only while its tenant is ACTIVE or SUSPENDED")
    void trustFollowsStatus(String status, int expected) throws Exception {
        if (!"NONE".equals(status)) {
            TestDb.seedTenant("trust-labs", status);
        }
        String token = KeycloakTestServer.tenantUserToken("trust-labs");

        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + PLATFORM_API))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "TS-003-31 the same token stops working once its tenant is {0}")
    @CsvSource({"FAILED", "PROVISIONING"})
    @DisplayName("TS-003-31 the same token stops working when its tenant leaves ACTIVE/SUSPENDED")
    void trustIsCheckedOnEveryRequest(String status) throws Exception {
        TestDb.seedTenant("trust-labs", "ACTIVE");
        String token = KeycloakTestServer.tenantUserToken("trust-labs");
        assertThat(call(token)).isEqualTo(403);

        TestDb.execute("UPDATE control.tenants SET status = '" + status + "' WHERE slug = 'trust-labs'");

        assertThat(call(token)).isEqualTo(401);
    }

    private int call(String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + PLATFORM_API))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
