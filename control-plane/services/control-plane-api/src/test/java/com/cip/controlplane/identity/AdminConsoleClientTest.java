package com.cip.controlplane.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cip.controlplane.support.KeycloakTestServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Platform Admin Console's Keycloak client (spec 010 plan D5): in the realm file with its URLs from
 * {@code CP_ADMIN_CONSOLE_URL}, and as Keycloak imported it.
 *
 * <p>Spec 010, task T01: TS-010-10.
 */
class AdminConsoleClientTest {

    private static final String CONSOLE = KeycloakTestServer.ADMIN_CONSOLE_URL;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @DisplayName("TS-010-10 the realm file's admin-console client: code flow with PKCE only, URLs from CP_ADMIN_CONSOLE_URL")
    void realmFile() throws Exception {
        JsonNode client = clientIn(json.readTree(Files.readString(KeycloakTestServer.realmFile())));

        assertFlowsAndPkce(client);
        assertThat(strings(client.get("redirectUris"))).containsExactly("${CP_ADMIN_CONSOLE_URL}/auth/callback");
        assertThat(strings(client.get("webOrigins"))).containsExactly("${CP_ADMIN_CONSOLE_URL}");
        assertThat(client.get("attributes").get("post.logout.redirect.uris").asString())
                .isEqualTo("${CP_ADMIN_CONSOLE_URL}/signed-out");
        assertThat(client.has("secret")).as("no secret in the repository").isFalse();
    }

    @Test
    @DisplayName("TS-010-10 Keycloak imported admin-console with the configured URLs; its secret expires (rotation policy)")
    void imported() {
        JsonNode client = KeycloakTestServer.adminRead("/admin/realms/" + KeycloakTestServer.PLATFORM
                + "/clients?clientId=admin-console").get(0);

        assertFlowsAndPkce(client);
        assertThat(strings(client.get("redirectUris"))).containsExactly(CONSOLE + "/auth/callback");
        assertThat(strings(client.get("webOrigins"))).containsExactly(CONSOLE);
        assertThat(client.get("attributes").get("post.logout.redirect.uris").asString()).isEqualTo(CONSOLE + "/signed-out");
    }

    @Test
    @DisplayName("TS-010-10 a regenerated admin-console secret expires in 90 days (plan 003 D10)")
    void secretRotates() {
        String id = KeycloakTestServer.adminRead("/admin/realms/" + KeycloakTestServer.PLATFORM
                + "/clients?clientId=admin-console").get(0).get("id").asString();

        KeycloakTestServer.adminCreate("/admin/realms/" + KeycloakTestServer.PLATFORM + "/clients/" + id + "/client-secret",
                java.util.Map.of());

        JsonNode attributes = KeycloakTestServer.adminRead("/admin/realms/" + KeycloakTestServer.PLATFORM + "/clients/" + id)
                .get("attributes");
        long expiresIn = attributes.get("client.secret.expiration.time").asLong() - Instant.now().getEpochSecond();
        assertThat(expiresIn).isBetween(90L * 86400 - 300, 90L * 86400 + 300);
    }

    private static void assertFlowsAndPkce(JsonNode client) {
        assertThat(client.get("publicClient").asBoolean()).as("confidential").isFalse();
        assertThat(client.get("standardFlowEnabled").asBoolean()).isTrue();
        assertThat(client.get("implicitFlowEnabled").asBoolean()).isFalse();
        assertThat(client.get("directAccessGrantsEnabled").asBoolean()).isFalse();
        assertThat(client.get("serviceAccountsEnabled").asBoolean()).isFalse();
        assertThat(client.get("attributes").get("pkce.code.challenge.method").asString()).isEqualTo("S256");
    }

    private static JsonNode clientIn(JsonNode realm) {
        for (JsonNode client : realm.get("clients")) {
            if ("admin-console".equals(client.get("clientId").asString())) {
                return client;
            }
        }
        throw new AssertionError("client admin-console not in the realm file");
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }
}
