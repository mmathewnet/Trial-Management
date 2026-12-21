package com.cip.controlplane.support;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One Keycloak container per test JVM (test spec section 2). It imports the same {@code platform} realm as the local
 * environment ({@code local/keycloak/platform-realm.json}); test users, the test login client and tenant realms are
 * added through the admin API with random passwords, so no credential is stored in the repository.
 *
 * <p>Spec 001, task T07.
 */
public final class KeycloakTestServer {

    /** Keep in step with {@code local/docker-compose.yml}. */
    private static final String IMAGE = "quay.io/keycloak/keycloak:26.8.3";

    public static final String PLATFORM = "platform";
    /** Public client with password login, used only by tests to sign users in. */
    public static final String TEST_CLIENT = "cp-test";
    /**
     * The control plane's Keycloak admin user in realm {@code master}: role {@code create-realm} only, signing in
     * through {@code admin-cli} (plan 003 D2, changed in T01: Keycloak 26 refuses client-credentials tokens on its
     * Admin API).
     */
    public static final String IDENTITY_USER = "cp-identity";

    /** The console's base URL the realm file's client {@code admin-console} is imported with (spec 010 plan D5). */
    public static final String ADMIN_CONSOLE_URL = "https://admin.cip.test";

    /** Confidential client whose access tokens live five seconds, for the expiry test. */
    public static final String SHORT_LIVED_CLIENT = "cp-test-short-lived";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    /** A hung Keycloak call fails the test instead of blocking the build. */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String IDENTITY_SECRET = randomSecret();

    private static final Map<String, String> USER_PASSWORDS = new ConcurrentHashMap<>();
    private static final Map<String, String> CLIENT_SECRETS = new ConcurrentHashMap<>();

    private static final GenericContainer<?> CONTAINER = start();

    static {
        setUpPlatformRealm();
        setUpIdentityClient();
    }

    private KeycloakTestServer() {
    }

    /** Base URL as it appears in token issuers. */
    public static String url() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(8080);
    }

    public static String issuer(String realm) {
        return url() + "/realms/" + realm;
    }

    // ----- tokens -----

    /** Access token of a {@code platform} user: {@code pa-user} (platform-admin) or {@code ps-user} (platform-support). */
    public static String platformUserToken(String username) {
        return passwordToken(PLATFORM, username);
    }

    /** Access token of a machine client in realm {@code platform}, by client credentials. */
    public static String clientToken(String clientId) {
        return token(PLATFORM, Map.of("grant_type", "client_credentials", "client_id", clientId,
                "client_secret", clientSecret(clientId)));
    }

    /** Access token of user {@code member1} (role {@code tenant-admin}) in tenant realm {@code t-<slug>}. */
    public static String tenantUserToken(String slug) {
        String realm = "t-" + slug;
        ensureTenantRealm(realm);
        return passwordToken(realm, "member1");
    }

    /** Access and refresh token of a signed-in user. */
    public record Tokens(String access, String refresh) {
    }

    /** Signs in {@code member1} of tenant realm {@code t-<slug>} with a password, as a browser session would. */
    public static Tokens tenantUserSignIn(String slug) {
        String realm = "t-" + slug;
        ensureTenantRealm(realm);
        JsonNode response = JSON.readTree(tokenResponse(realm, Map.of("grant_type", "password", "client_id", TEST_CLIENT,
                "username", "member1", "password", USER_PASSWORDS.get(realm + "/member1"))).body());
        return new Tokens(response.get("access_token").asString(), response.get("refresh_token").asString());
    }

    /** Whether a refresh token is still accepted by its realm. */
    public static boolean refreshWorks(String realm, String refreshToken) {
        return tokenResponse(realm, Map.of("grant_type", "refresh_token", "client_id", TEST_CLIENT,
                "refresh_token", refreshToken)).statusCode() == 200;
    }

    /** Whether a realm is enabled (a disabled realm refuses every sign-in). */
    public static boolean realmEnabled(String realm) {
        return adminGet("/admin/realms/" + realm).get("enabled").asBoolean();
    }

    /** Access token of Keycloak's own administrator, from realm {@code master}. */
    public static String masterAdminToken() {
        return token("master", Map.of("grant_type", "password", "client_id", "admin-cli",
                "username", "admin", "password", ADMIN_PASSWORD));
    }

    // ----- set-up -----

    private static GenericContainer<?> start() {
        Path realmFile = realmFile();
        if (!Files.isRegularFile(realmFile)) {
            throw new IllegalStateException("Realm file not found: " + realmFile);
        }
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withExposedPorts(8080)
                .withNetwork(TestNetwork.NETWORK)
                .withNetworkAliases("keycloak")
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
                .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
                .withEnv("CP_ADMIN_CONSOLE_URL", ADMIN_CONSOLE_URL)
                .withCommand("start-dev", "--import-realm")
                .withCopyFileToContainer(MountableFile.forHostPath(realmFile),
                        "/opt/keycloak/data/import/platform-realm.json")
                .waitingFor(Wait.forHttp("/realms/" + PLATFORM).forPort(8080).forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)));
        container.start();
        return container;
    }

    private static void setUpPlatformRealm() {
        // "profile" as the console's client has it, so user tokens carry a display name (spec 010 D6).
        createClient(PLATFORM, Map.of("clientId", TEST_CLIENT, "publicClient", true,
                "directAccessGrantsEnabled", true, "standardFlowEnabled", false,
                "defaultClientScopes", List.of("basic", "roles", "profile")));
        createClient(PLATFORM, Map.of("clientId", SHORT_LIVED_CLIENT, "publicClient", false,
                "serviceAccountsEnabled", true, "standardFlowEnabled", false,
                "attributes", Map.of("access.token.lifespan", "5"),
                "defaultClientScopes", List.of("basic", "roles", "tenants:read")));
        createUser(PLATFORM, "pa-user", "platform-admin");
        createUser(PLATFORM, "ps-user", "platform-support");
    }

    /** Password of {@link #IDENTITY_USER}, random per run. */
    public static String identityPassword() {
        return IDENTITY_SECRET;
    }

    /** Access token of {@link #IDENTITY_USER} through {@code admin-cli}, as the control plane gets it. */
    public static String identityToken() {
        return token("master", Map.of("grant_type", "password", "client_id", "admin-cli",
                "username", IDENTITY_USER, "password", IDENTITY_SECRET));
    }

    /** Deletes every tenant realm ({@code t-*}), including fixture realms, which are then created again on demand. */
    public static synchronized void deleteTenantRealms() {
        for (JsonNode realm : adminGet("/admin/realms")) {
            String name = realm.get("realm").asString();
            if (name.startsWith("t-")) {
                deleteRealm(name);
                USER_PASSWORDS.keySet().removeIf(key -> key.startsWith(name + "/"));
            }
        }
    }

    /**
     * Test-only: lets a provisioned tenant's first admin sign in with a password. Sets the password, clears required
     * actions and adds a public client {@code cp-test} with direct grants and the {@code tenant} scope (the real client
     * {@code data-plane-web} has direct grants off). Returns an access token.
     */
    public static String signInAsFirstAdmin(String realm, String email) {
        return firstAdminSignIn(realm, email).access();
    }

    /**
     * Like {@link #signInAsFirstAdmin}, returning access and refresh token. The password is set once per realm and
     * user; later calls sign in again with it, as a returning user would.
     */
    public static Tokens firstAdminSignIn(String realm, String email) {
        String password = USER_PASSWORDS.computeIfAbsent(realm + "/" + email, key -> {
            String userId = adminGet("/admin/realms/" + realm + "/users?exact=true&email=" + email).get(0).get("id").asString();
            String secret = randomSecret();
            admin("PUT", "/admin/realms/" + realm + "/users/" + userId + "/reset-password",
                    Map.of("type", "password", "value", secret, "temporary", false));
            admin("PUT", "/admin/realms/" + realm + "/users/" + userId,
                    Map.of("requiredActions", List.of(), "firstName", "First", "lastName", "Admin"));
            if (adminGet("/admin/realms/" + realm + "/clients?clientId=" + TEST_CLIENT).isEmpty()) {
                createClient(realm, Map.of("clientId", TEST_CLIENT, "publicClient", true, "directAccessGrantsEnabled", true,
                        "standardFlowEnabled", false, "defaultClientScopes", List.of("basic", "tenant")));
            }
            return secret;
        });
        JsonNode response = JSON.readTree(tokenResponse(realm, Map.of("grant_type", "password", "client_id", TEST_CLIENT,
                "username", email, "password", password, "scope", "openid")).body());
        return new Tokens(response.get("access_token").asString(), response.get("refresh_token").asString());
    }

    /** The {@code platform} realm file the container imported (the one deployed, {@code local/keycloak}). */
    public static Path realmFile() {
        return Path.of(System.getProperty("ctms.keycloakRealm", "../../local/keycloak/platform-realm.json"))
                .toAbsolutePath().normalize();
    }

    /** Admin API POST as Keycloak's administrator. */
    public static void adminCreate(String path, Object body) {
        admin("POST", path, body);
    }

    /** Admin API GET as Keycloak's administrator, for checks in tests. */
    public static JsonNode adminRead(String path) {
        return adminGet(path);
    }

    /** Admin API PUT as Keycloak's administrator, for changing a realm by hand in tests. */
    public static void adminWrite(String path, Object body) {
        admin("PUT", path, body);
    }

    /** Admin API DELETE as Keycloak's administrator. */
    public static void adminDelete(String path) {
        admin("DELETE", path, Map.of());
    }

    /** Deletes a realm as Keycloak's administrator; no error if it does not exist. */
    public static void deleteRealm(String realm) {
        try {
            admin("DELETE", "/admin/realms/" + realm, Map.of());
        } catch (IllegalStateException e) {
            if (!e.getMessage().contains("404")) {
                throw e;
            }
        }
    }

    /** Production-like bootstrap of the control plane's Keycloak admin user (plan 003 D2, task T01). */
    private static void setUpIdentityClient() {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", IDENTITY_USER);
        user.put("enabled", true);
        user.put("email", IDENTITY_USER + "@cip.test");
        user.put("emailVerified", true);
        user.put("firstName", "Control");
        user.put("lastName", "Plane");
        user.put("credentials", List.of(Map.of("type", "password", "value", IDENTITY_SECRET, "temporary", false)));
        admin("POST", "/admin/realms/master/users", user);
        String userId = adminGet("/admin/realms/master/users?exact=true&username=" + IDENTITY_USER).get(0).get("id").asString();
        JsonNode role = adminGet("/admin/realms/master/roles/create-realm");
        admin("POST", "/admin/realms/master/users/" + userId + "/role-mappings/realm", List.of(role));
    }

    private static synchronized void ensureTenantRealm(String realm) {
        if (USER_PASSWORDS.containsKey(realm + "/member1")) {
            return;
        }
        String password = randomSecret();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "member1");
        user.put("enabled", true);
        user.put("email", "member1@example.test");
        user.put("emailVerified", true);
        user.put("firstName", "Member");
        user.put("lastName", "One");
        user.put("credentials", List.of(Map.of("type", "password", "value", password, "temporary", false)));
        user.put("realmRoles", List.of("tenant-admin"));
        // A realm created without a client-scope list gets Keycloak's built-in scopes (sub, realm roles).
        admin("POST", "/admin/realms", Map.of(
                "realm", realm,
                "enabled", true,
                "roles", Map.of("realm", List.of(Map.of("name", "tenant-admin"))),
                "clients", List.of(Map.of("clientId", TEST_CLIENT, "publicClient", true,
                        "directAccessGrantsEnabled", true, "standardFlowEnabled", false)),
                "users", List.of(user)));
        USER_PASSWORDS.put(realm + "/member1", password);
    }

    private static void createClient(String realm, Map<String, Object> client) {
        admin("POST", "/admin/realms/" + realm + "/clients", client);
    }

    private static void createUser(String realm, String username, String role) {
        String password = randomSecret();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", username);
        user.put("enabled", true);
        user.put("email", username + "@example.test");
        user.put("emailVerified", true);
        user.put("firstName", "Test");
        user.put("lastName", username);
        user.put("credentials", List.of(Map.of("type", "password", "value", password, "temporary", false)));
        admin("POST", "/admin/realms/" + realm + "/users", user);
        String userId = adminGet("/admin/realms/" + realm + "/users?exact=true&username=" + username).get(0).get("id").asString();
        JsonNode roleRep = adminGet("/admin/realms/" + realm + "/roles/" + role);
        admin("POST", "/admin/realms/" + realm + "/users/" + userId + "/role-mappings/realm", List.of(roleRep));
        // Test users sign in with a password grant: no required actions, not even the operators' CONFIGURE_TOTP
        // (spec 003 D9), which Keycloak adds to every new platform user.
        admin("PUT", "/admin/realms/" + realm + "/users/" + userId, Map.of("requiredActions", List.of()));
        USER_PASSWORDS.put(realm + "/" + username, password);
    }

    /** Secret of a confidential client in realm {@code platform}, read through the admin API. */
    public static String clientSecret(String clientId) {
        return CLIENT_SECRETS.computeIfAbsent(clientId, id -> {
            String internalId = adminGet("/admin/realms/" + PLATFORM + "/clients?clientId=" + id).get(0).get("id").asString();
            return adminGet("/admin/realms/" + PLATFORM + "/clients/" + internalId + "/client-secret").get("value").asString();
        });
    }

    private static String passwordToken(String realm, String username) {
        String password = USER_PASSWORDS.get(realm + "/" + username);
        if (password == null) {
            throw new IllegalArgumentException("Unknown test user " + realm + "/" + username);
        }
        return token(realm, Map.of("grant_type", "password", "client_id", TEST_CLIENT,
                "username", username, "password", password));
    }

    // ----- HTTP -----

    private static String token(String realm, Map<String, String> form) {
        HttpResponse<String> response = tokenResponse(realm, form);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Token request to " + realm + " returned " + response.statusCode());
        }
        return JSON.readTree(response.body()).get("access_token").asString();
    }

    private static HttpResponse<String> tokenResponse(String realm, Map<String, String> form) {
        String body = form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(issuer(realm) + "/protocol/openid-connect/token")).timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void admin(String method, String path, Object body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url() + path)).timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + masterAdminToken())
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build();
        send(request);
    }

    private static JsonNode adminGet(String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url() + path)).timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + masterAdminToken())
                .GET()
                .build();
        return JSON.readTree(send(request));
    }

    private static String send(HttpRequest request) {
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("Keycloak " + request.method() + " " + request.uri().getPath()
                        + " returned " + response.statusCode() + ": " + response.body());
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Every secret the tests make starts with {@link #SECRET_MARKER}, so the log scan can find any that leaks
     * (TS-003-36): Keycloak's admin password, {@code cp-identity}'s password, test users' passwords.
     */
    public static String randomSecret() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return SECRET_MARKER + HexFormat.of().formatHex(bytes);
    }

    /** Keep in step with the log scan in build.gradle.kts. */
    public static final String SECRET_MARKER = "tsecret";
}
