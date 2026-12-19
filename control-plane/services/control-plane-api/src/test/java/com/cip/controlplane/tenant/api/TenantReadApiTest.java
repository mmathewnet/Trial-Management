package com.cip.controlplane.tenant.api;

import static com.cip.controlplane.support.TestApi.TENANTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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

import tools.jackson.databind.JsonNode;

/**
 * Search, list, detail and history (plan sections 6 and 9).
 *
 * <p>Spec 001, task T11: TS-001-23, TS-001-24, TS-001-34, TS-001-36 (search query), TS-001-37 (real endpoint).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TenantReadApiTest extends KeycloakIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    private TestApi api;
    private String support;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
        support = KeycloakTestServer.platformUserToken("ps-user");
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    // ----- TS-001-23 -----

    @Test
    @DisplayName("TS-001-23 search by slug prefix")
    void searchBySlugPrefix() {
        api.createTenant("acme-labs", "Acme Labs", "a@acme.example");
        api.createTenant("acme-bio", "Acme Bio", "b@acme.example");
        api.createTenant("beta-labs", "Beta Labs", "c@beta.example");

        assertThat(slugs(search(Map.of("query", "acme")))).containsExactlyInAnyOrder("acme-labs", "acme-bio");
    }

    @Test
    @DisplayName("TS-001-23 search by display-name prefix, ignoring case")
    void searchByNamePrefix() {
        api.createTenant("tenant-one", "Northwind Research", "a@north.example");
        api.createTenant("tenant-two", "Contoso Trials", "b@contoso.example");

        assertThat(slugs(search(Map.of("query", "nORTHwind")))).containsExactly("tenant-one");
    }

    @Test
    @DisplayName("TS-001-23 search by exact admin email; a partial email does not match")
    void searchByExactEmail() {
        api.createTenant("acme-labs", "Acme Labs", "admin@acme.example");
        api.createTenant("beta-labs", "Beta Labs", "admin@beta.example");

        assertThat(slugs(search(Map.of("query", "ADMIN@acme.example")))).containsExactly("acme-labs");
        assertThat(slugs(search(Map.of("query", "admin@acme")))).isEmpty();
        assertThat(slugs(search(Map.of("query", "acme.example")))).isEmpty();
    }

    @Test
    @DisplayName("TS-001-23 filter by status")
    void filterByStatus() {
        UUID active = api.createTenant("acme-labs", "Acme Labs", "a@acme.example");
        api.createTenant("beta-labs", "Beta Labs", "b@beta.example");
        TestDb.execute("UPDATE control.tenants SET status = 'ACTIVE' WHERE id = '" + active + "'");

        assertThat(slugs(search(Map.of("status", "ACTIVE")))).containsExactly("acme-labs");
        assertThat(slugs(search(Map.of("status", "REQUESTED")))).containsExactly("beta-labs");
        assertThat(slugs(search(Map.of("status", "ACTIVE", "query", "beta")))).isEmpty();
    }

    @Test
    @DisplayName("TS-001-23 cursor pagination returns every tenant exactly once, in creation order")
    void cursorPagination() {
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            String slug = "tenant-" + (char) ('a' + i) + "xx";
            api.createTenant(slug, "Tenant " + i, "t" + i + "@example.test");
            created.add(slug);
        }

        List<String> seen = new ArrayList<>();
        String after = null;
        int pages = 0;
        do {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("page[size]", "3");
            if (after != null) {
                query.put("page[after]", after);
            }
            JsonNode page = search(query);
            page.get("items").forEach(item -> seen.add(item.get("slug").asString()));
            JsonNode next = page.get("page").get("next");
            after = next == null || next.isNull() ? null : next.asString();
            pages++;
        } while (after != null && pages < 10);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).containsExactlyElementsOf(created);
    }

    @Test
    @DisplayName("TS-001-23 the default page size is 25")
    void defaultPageSize() {
        for (int i = 0; i < 26; i++) {
            TestDb.execute(insertSql("t" + String.format("%02d", i) + "-x", "Tenant " + i));
        }
        JsonNode first = search(Map.of());

        assertThat(first.get("items")).hasSize(25);
        assertThat(first.get("page").get("next").isNull()).isFalse();
    }

    @ParameterizedTest(name = "TS-001-23 invalid parameter {0} returns 422")
    @ValueSource(strings = {"page[size]=0", "page[size]=101", "page[size]=abc", "page[after]=not-a-cursor",
            "status=DELETED"})
    @DisplayName("TS-001-23 invalid list parameters return 422")
    void invalidParameters(String parameter) {
        String[] pair = parameter.split("=", 2);
        api.assertProblem(api.get(TENANTS, Map.of(pair[0], pair[1]), support), 422, "validation-error");
    }

    @Test
    @DisplayName("TS-001-23 a query longer than 200 characters returns 422")
    void queryTooLong() {
        api.assertProblem(api.get(TENANTS, Map.of("query", "a".repeat(201)), support), 422, "validation-error");
    }

    // ----- TS-001-24 -----

    @Test
    @DisplayName("TS-001-24 history is listed newest first")
    void historyNewestFirst() {
        UUID id = api.createTenant("acme-labs", "Acme Labs", "a@acme.example");
        TestDb.execute("INSERT INTO control.tenant_status_history (tenant_id, from_status, to_status, actor, at) VALUES "
                + "('" + id + "', 'REQUESTED', 'PROVISIONING', 'system', now() + interval '1 minute'), "
                + "('" + id + "', 'PROVISIONING', 'ACTIVE', 'system', now() + interval '2 minutes')");

        HttpResponse<String> response = api.get(TENANTS + "/" + id + "/history", support);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        List<String> transitions = new ArrayList<>();
        api.body(response).get("items").forEach(item -> transitions.add(
                (item.get("fromStatus").isNull() ? "-" : item.get("fromStatus").asString()) + ">"
                        + item.get("toStatus").asString()));
        assertThat(transitions).containsExactly("PROVISIONING>ACTIVE", "REQUESTED>PROVISIONING", "->REQUESTED");
        JsonNode creation = api.body(response).get("items").get(2);
        assertThat(creation.get("actor").asString()).isEqualTo("client:crm-writer");
        assertThat(creation.has("at")).isTrue();
    }

    @Test
    @DisplayName("TS-001-24 history of an unknown tenant returns 404")
    void historyUnknownTenant() {
        api.assertProblem(api.get(TENANTS + "/" + UUID.randomUUID() + "/history", support), 404, "not-found");
    }

    // ----- TS-001-34 -----

    @Test
    @DisplayName("TS-001-34 list responses contain no admin email and no infrastructure names")
    void listHidesEmailAndInfrastructure() {
        api.createTenant("acme-labs", "Acme Labs", "admin@acme.example");

        HttpResponse<String> response = api.get(TENANTS, support);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).doesNotContain("admin@acme.example", "firstAdminEmail", "schemaName", "dbRole",
                "realmName", "tenant_acme_labs", "t-acme-labs");
        JsonNode item = api.body(response).get("items").get(0);
        assertThat(item.get("slug").asString()).isEqualTo("acme-labs");
        assertThat(item.get("subdomain").asString()).isEqualTo("acme-labs");
    }

    @Test
    @DisplayName("TS-001-34 detail and history contain no infrastructure names")
    void detailAndHistoryHideInfrastructure() {
        UUID id = api.createTenant("acme-labs", "Acme Labs", "admin@acme.example");

        for (String path : List.of(TENANTS + "/" + id, TENANTS + "/" + id + "/history")) {
            assertThat(api.get(path, support).body()).as(path)
                    .doesNotContain("schemaName", "dbRole", "realmName", "tenant_acme_labs", "t-acme-labs");
        }
    }

    // ----- TS-001-36 -----

    @ParameterizedTest(name = "TS-001-36 search query \"{0}\" is plain text")
    @ValueSource(strings = {"'; DROP TABLE control.tenants; --", "tenant_x; SET ROLE cp_migrator", "%", "_", "\\",
            "a%", "\u0430cme"})
    @DisplayName("TS-001-36 injection and wildcard search queries are treated as plain text")
    void searchQueryIsPlainText(String query) {
        api.createTenant("acme-labs", "Acme Labs", "a@acme.example");

        HttpResponse<String> response = api.get(TENANTS, Map.of("query", query), support);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(api.body(response).get("items")).isEmpty();
        assertThat(TestDb.count("control.tenants")).isEqualTo(1);
    }

    // ----- TS-001-37 -----

    @Test
    @DisplayName("TS-001-37 malformed and unknown tenant ids return the same 404")
    void malformedAndUnknownIdOnRealEndpoint() {
        HttpResponse<String> unknown = api.get(TENANTS + "/" + UUID.randomUUID(), support);
        HttpResponse<String> malformed = api.get(TENANTS + "/not-a-uuid", support);

        api.assertProblem(unknown, 404, "not-found");
        api.assertProblem(malformed, 404, "not-found");
        for (String field : List.of("type", "title", "status", "detail")) {
            assertThat(api.body(malformed).get(field)).isEqualTo(api.body(unknown).get(field));
        }
    }

    // ----- permissions -----

    @Test
    @DisplayName("T11 crm-reader can list tenants; crm-writer cannot")
    void readPermissions() {
        assertThat(api.get(TENANTS, KeycloakTestServer.clientToken("crm-reader")).statusCode()).isEqualTo(200);
        api.assertProblem(api.get(TENANTS, KeycloakTestServer.clientToken("crm-writer")), 403, "forbidden");
    }

    // ----- helpers -----

    private JsonNode search(Map<String, String> query) {
        HttpResponse<String> response = api.get(TENANTS, query, support);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return api.body(response);
    }

    private static List<String> slugs(JsonNode page) {
        List<String> slugs = new ArrayList<>();
        page.get("items").forEach(item -> slugs.add(item.get("slug").asString()));
        Set<String> unique = new HashSet<>(slugs);
        assertThat(unique).hasSameSizeAs(slugs);
        return slugs;
    }

    private static String insertSql(String slug, String name) {
        String schema = "tenant_" + slug.replace('-', '_');
        return "INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, schema_name, "
                + "db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('" + UUID.randomUUID()
                + "', '" + slug + "', '" + name + "', 'growth', 'x@example.test', 'REQUESTED', '" + schema + "', '"
                + schema + "_rw', 't-" + slug + "', '" + slug + "', clock_timestamp(), 'test', now())";
    }
}
