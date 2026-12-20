package com.cip.controlplane.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cip.controlplane.support.KeycloakTestServer;

/**
 * Least privilege of the control plane's Keycloak admin user {@code cp-identity} (plan 003 D2): it creates realms
 * and manages the realms it created, and nothing else.
 *
 * <p>Spec 003, task T01: TS-003-30.
 */
class KeycloakAdminAccessTest {

    private static final String REALM = "t-access-probe";

    private HttpClient http;
    private String token;

    @BeforeEach
    void setUp() {
        http = HttpClient.newHttpClient();
        token = KeycloakTestServer.identityToken();
        KeycloakTestServer.deleteRealm(REALM);
    }

    @AfterEach
    void tearDown() {
        KeycloakTestServer.deleteRealm(REALM);
        http.close();
    }

    @Test
    @DisplayName("TS-003-30 cp-identity creates a realm and can then read and change it")
    void managesRealmsItCreated() throws Exception {
        assertThat(call("POST", "/admin/realms", "{\"realm\":\"" + REALM + "\",\"enabled\":true}")).isEqualTo(201);

        // A fresh token carries the roles Keycloak granted on the new realm.
        token = KeycloakTestServer.identityToken();
        assertThat(call("GET", "/admin/realms/" + REALM, null)).isEqualTo(200);
        assertThat(call("PUT", "/admin/realms/" + REALM, "{\"displayName\":\"Probe\"}")).isEqualTo(204);
        assertThat(call("POST", "/admin/realms/" + REALM + "/roles", "{\"name\":\"tenant-admin\"}")).isEqualTo(201);
    }

    @Test
    @DisplayName("TS-003-30 cp-identity can neither read the settings of nor change the platform or master realm")
    void cannotTouchOtherRealms() throws Exception {
        // Keycloak answers any realm administrator with a minimal summary (name, display name, a few flags), like the
        // realm's public pages; none of its configuration, users, clients or secrets.
        HttpResponse<String> platform = response("GET", "/admin/realms/platform");
        assertThat(platform.statusCode()).isIn(200, 403);
        assertThat(platform.body()).doesNotContain("smtpServer", "passwordPolicy", "clients", "users", "identityProviders",
                "attributes", "requiredActions", "secret", "otpPolicy");
        assertThat(call("GET", "/admin/realms/platform/users", null)).isEqualTo(403);
        assertThat(call("POST", "/admin/realms/platform/users", "{\"username\":\"intruder\",\"enabled\":true}")).isEqualTo(403);
        assertThat(call("PUT", "/admin/realms/platform", "{\"enabled\":false}")).isEqualTo(403);
        assertThat(call("GET", "/admin/realms/master/users", null)).isEqualTo(403);
        assertThat(call("GET", "/admin/realms/master/clients", null)).isEqualTo(403);
    }

    private HttpResponse<String> response(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(KeycloakTestServer.url() + path))
                .header("Authorization", "Bearer " + token).method(method, HttpRequest.BodyPublishers.noBody()).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private int call(String method, String path, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(KeycloakTestServer.url() + path))
                .header("Authorization", "Bearer " + token);
        if (json != null) {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return response.statusCode();
    }
}
