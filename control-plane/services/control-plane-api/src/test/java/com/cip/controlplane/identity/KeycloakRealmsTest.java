package com.cip.controlplane.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.identity.infrastructure.KeycloakRealms;
import com.cip.controlplane.identity.infrastructure.RealmTemplate;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;

import tools.jackson.databind.JsonNode;

/**
 * A tenant realm brought to template v1 through the Keycloak Admin API as {@code cp-identity} (plan 003 D3, D5).
 *
 * <p>Spec 003, task T03: TS-003-10, TS-003-12, TS-003-33.
 */
@SpringBootTest
class KeycloakRealmsTest extends KeycloakIntegrationTest {

    private static final String SLUG = "realm-labs";
    private static final String REALM = "t-" + SLUG;
    private static final UUID TENANT = UUID.randomUUID();

    @Autowired
    private KeycloakRealms realms;

    private final RealmTemplate.Tenant tenant = new RealmTemplate.Tenant(TENANT, SLUG, REALM, "Realm Labs");

    @BeforeEach
    void clean() {
        KeycloakTestServer.deleteRealm(REALM);
    }

    @AfterEach
    void drop() {
        KeycloakTestServer.deleteRealm(REALM);
    }

    @Test
    @DisplayName("TS-003-33 a tenant realm has the v1 settings: no registration, PKCE, own subdomain only, lifetimes")
    void templateSettings() {
        realms.ensureRealm(tenant);

        JsonNode realm = KeycloakTestServer.adminRead("/admin/realms/" + REALM);
        assertThat(realm.get("enabled").asBoolean()).isTrue();
        assertThat(realm.get("registrationAllowed").asBoolean()).isFalse();
        assertThat(realm.get("bruteForceProtected").asBoolean()).isTrue();
        assertThat(realm.get("passwordPolicy").asString()).contains("length(12)", "notUsername", "notEmail");
        assertThat(realm.get("accessTokenLifespan").asInt()).isEqualTo(300);
        assertThat(realm.get("ssoSessionIdleTimeout").asInt()).isEqualTo(1800);
        assertThat(realm.get("smtpServer").get("host").asString()).isEqualTo("mailpit");

        JsonNode client = client();
        assertThat(client.get("publicClient").asBoolean()).isTrue();
        assertThat(client.get("standardFlowEnabled").asBoolean()).isTrue();
        assertThat(client.get("implicitFlowEnabled").asBoolean()).isFalse();
        assertThat(client.get("directAccessGrantsEnabled").asBoolean()).isFalse();
        assertThat(client.get("serviceAccountsEnabled").asBoolean()).isFalse();
        assertThat(client.get("attributes").get("pkce.code.challenge.method").asString()).isEqualTo("S256");
        assertThat(strings(client.get("redirectUris"))).containsExactly("https://" + SLUG + ".cip.test/*");
        assertThat(strings(client.get("webOrigins"))).containsExactly("https://" + SLUG + ".cip.test");

        assertThat(defaultScopes()).contains("tenant");
        Map<String, String> mappers = mappers();
        assertThat(mappers).containsEntry("tenant_id", TENANT.toString()).containsEntry("tenant_slug", SLUG)
                .containsKey("roles");
        assertThat(KeycloakTestServer.adminRead("/admin/realms/" + REALM + "/roles/tenant-admin").get("name").asString())
                .isEqualTo("tenant-admin");
    }

    @Test
    @DisplayName("TS-003-10 bringing a realm to the template a second time changes nothing")
    void idempotent() {
        realms.ensureRealm(tenant);
        Map<String, Object> once = snapshot();

        realms.ensureRealm(tenant);

        assertThat(snapshot()).isEqualTo(once);
    }

    @Test
    @DisplayName("TS-003-12 a realm changed by hand is brought back to the template")
    void repairsDrift() {
        realms.ensureRealm(tenant);
        Map<String, Object> clean = snapshot();
        KeycloakTestServer.adminWrite("/admin/realms/" + REALM, Map.of("bruteForceProtected", false, "registrationAllowed", true));
        String clientId = client().get("id").asString();
        KeycloakTestServer.adminWrite("/admin/realms/" + REALM + "/clients/" + clientId,
                Map.of("clientId", "data-plane-web", "directAccessGrantsEnabled", true, "redirectUris", List.of("*")));
        KeycloakTestServer.adminDelete("/admin/realms/" + REALM + "/clients/" + clientId + "/default-client-scopes/" + scopeId());
        assertThat(snapshot()).isNotEqualTo(clean);

        realms.ensureRealm(tenant);

        assertThat(snapshot()).isEqualTo(clean);
    }

    // ----- helpers -----

    private static JsonNode client() {
        return KeycloakTestServer.adminRead("/admin/realms/" + REALM + "/clients?clientId=data-plane-web").get(0);
    }

    private static String scopeId() {
        for (JsonNode scope : KeycloakTestServer.adminRead("/admin/realms/" + REALM + "/client-scopes")) {
            if ("tenant".equals(scope.get("name").asString())) {
                return scope.get("id").asString();
            }
        }
        throw new AssertionError("scope tenant missing");
    }

    private static List<String> defaultScopes() {
        return strings(KeycloakTestServer.adminRead("/admin/realms/" + REALM + "/clients/" + client().get("id").asString()
                + "/default-client-scopes"), "name");
    }

    private static Map<String, String> mappers() {
        Map<String, String> mappers = new LinkedHashMap<>();
        for (JsonNode m : KeycloakTestServer.adminRead("/admin/realms/" + REALM + "/client-scopes/" + scopeId() + "/protocol-mappers/models")) {
            mappers.put(m.get("name").asString(), m.path("config").path("claim.value").asString(""));
        }
        return mappers;
    }

    private static Map<String, Object> snapshot() {
        JsonNode realm = KeycloakTestServer.adminRead("/admin/realms/" + REALM);
        JsonNode client = client();
        Map<String, Object> s = new LinkedHashMap<>();
        for (String field : List.of("enabled", "registrationAllowed", "bruteForceProtected", "passwordPolicy",
                "accessTokenLifespan", "ssoSessionIdleTimeout", "resetPasswordAllowed", "loginWithEmailAllowed")) {
            s.put(field, realm.path(field).toString());
        }
        s.put("smtp", realm.path("smtpServer").toString());
        for (String field : List.of("publicClient", "standardFlowEnabled", "implicitFlowEnabled", "directAccessGrantsEnabled",
                "redirectUris", "webOrigins")) {
            s.put("client." + field, client.path(field).toString());
        }
        s.put("client.pkce", client.path("attributes").path("pkce.code.challenge.method").asString(""));
        s.put("defaultScopes", new ArrayList<>(defaultScopes()).stream().sorted().toList());
        s.put("mappers", mappers());
        return s;
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }

    private static List<String> strings(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.get(field).asString()));
        return out;
    }
}
