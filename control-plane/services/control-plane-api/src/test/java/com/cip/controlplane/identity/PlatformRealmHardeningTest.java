package com.cip.controlplane.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cip.controlplane.support.KeycloakTestServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code platform} realm's hardening (spec 003 plan D9, D10), against the realm file the test Keycloak imported.
 *
 * <p>Spec 003, task T08: TS-003-34, TS-003-35.
 */
class PlatformRealmHardeningTest {

    private static final String PLATFORM = KeycloakTestServer.PLATFORM;
    /** Keycloak's built-in browser client of every realm, used here to drive a browser sign-in. */
    private static final String BROWSER_CLIENT = "account-console";
    private static final Pattern FORM_ACTION = Pattern.compile("<form[^>]*\\saction=\"([^\"]+)\"");
    private static final Pattern TOTP_SECRET = Pattern.compile("name=\"totpSecret\"[^>]*value=\"([^\"]+)\"|value=\"([^\"]+)\"[^>]*name=\"totpSecret\"");

    private final JsonMapper json = JsonMapper.builder().build();

    // ----- TS-003-34 -----

    @Test
    @DisplayName("TS-003-34 a new operator must set up TOTP; after that a password-only browser sign-in is refused")
    void operatorsNeedTotp() throws Exception {
        String username = "op-" + HexFormat.of().formatHex(new SecureRandom().generateSeed(4));
        String password = HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        KeycloakTestServer.adminCreate("/admin/realms/" + PLATFORM + "/users", Map.of("username", username, "enabled", true,
                "email", username + "@example.test", "emailVerified", true, "firstName", "New", "lastName", "Operator",
                "credentials", List.of(Map.of("type", "password", "value", password, "temporary", false))));
        JsonNode user = KeycloakTestServer.adminRead("/admin/realms/" + PLATFORM + "/users?exact=true&username=" + username).get(0);
        assertThat(strings(user.get("requiredActions"))).contains("CONFIGURE_TOTP");

        // First browser sign-in: after the password, the TOTP set-up page, no authorization code.
        Browser first = new Browser();
        HttpResponse<String> afterPassword = first.signInWithPassword(username, password);
        assertThat(first.codeIn(afterPassword)).isNull();
        Matcher secret = TOTP_SECRET.matcher(afterPassword.body());
        assertThat(secret.find()).as("TOTP set-up page, got: %s", outline(afterPassword)).isTrue();
        String totpSecret = unescape(secret.group(1) != null ? secret.group(1) : secret.group(2));

        // Set up TOTP: the browser is signed in (an authorization code comes back).
        HttpResponse<String> afterSetup = first.submit(afterPassword, Map.of("totp", totp(totpSecret), "totpSecret", totpSecret,
                "userLabel", "test"));
        assertThat(first.codeIn(afterSetup)).as("signed in after TOTP set-up").isNotNull();

        // A new browser with the password only: the one-time-code page, no authorization code; a wrong code fails.
        Browser second = new Browser();
        HttpResponse<String> passwordOnly = second.signInWithPassword(username, password);
        assertThat(second.codeIn(passwordOnly)).isNull();
        assertThat(passwordOnly.body()).contains("name=\"otp\"");
        HttpResponse<String> wrongCode = second.submit(passwordOnly, Map.of("otp", "000000".equals(totp(totpSecret)) ? "111111" : "000000"));
        assertThat(second.codeIn(wrongCode)).isNull();
        // The operator (random name) stays: the test Keycloak lives for this test run only.
    }

    @Test
    @DisplayName("TS-003-34 the realm file: browser flow always asks for OTP; no client allows the password grant")
    void realmFileHasNoPasswordGrant() throws Exception {
        JsonNode realm = json.readTree(Files.readString(KeycloakTestServer.realmFile()));

        assertThat(realm.get("browserFlow").asString()).isEqualTo("browser-otp");
        List<String> otpRequirements = new ArrayList<>();
        for (JsonNode flow : realm.get("authenticationFlows")) {
            for (JsonNode execution : flow.get("authenticationExecutions")) {
                if ("auth-otp-form".equals(execution.path("authenticator").asString())) {
                    otpRequirements.add(execution.get("requirement").asString());
                }
            }
        }
        assertThat(otpRequirements).containsExactly("REQUIRED");
        for (JsonNode client : realm.get("clients")) {
            assertThat(client.get("directAccessGrantsEnabled").asBoolean()).as(client.get("clientId").asString()).isFalse();
            assertThat(client.path("implicitFlowEnabled").asBoolean(false)).as(client.get("clientId").asString()).isFalse();
        }
        assertThat(realm.get("clients").findValuesAsString("clientId")).doesNotContain("cp-dev-login", KeycloakTestServer.TEST_CLIENT);
        assertThat(KeycloakTestServer.adminRead("/admin/realms/" + PLATFORM).get("browserFlow").asString()).isEqualTo("browser-otp");
    }

    // ----- TS-003-35 -----

    @Test
    @DisplayName("TS-003-35 client secrets expire after 90 days: policy in the realm file and active in Keycloak")
    void clientSecretRotation() throws Exception {
        JsonNode realm = json.readTree(Files.readString(KeycloakTestServer.realmFile()));
        JsonNode executor = realm.get("clientProfiles").get("profiles").get(0).get("executors").get(0);
        assertThat(executor.get("executor").asString()).isEqualTo("secret-rotation");
        assertThat(executor.get("configuration").get("expiration-period").asString()).isEqualTo(String.valueOf(90 * 86400));
        JsonNode active = KeycloakTestServer.adminRead("/admin/realms/" + PLATFORM + "/client-policies/policies").get("policies");
        assertThat(active.findValuesAsString("name")).contains("machine-client-secret-rotation");

        String clientId = "cp-test-rotation-" + HexFormat.of().formatHex(new SecureRandom().generateSeed(3));
        KeycloakTestServer.adminCreate("/admin/realms/" + PLATFORM + "/clients", Map.of("clientId", clientId, "publicClient", false,
                "serviceAccountsEnabled", true, "standardFlowEnabled", false));
        String id = KeycloakTestServer.adminRead("/admin/realms/" + PLATFORM + "/clients?clientId=" + clientId).get(0).get("id").asString();
        try {
            JsonNode attributes = KeycloakTestServer.adminRead("/admin/realms/" + PLATFORM + "/clients/" + id).get("attributes");
            long expiresIn = attributes.get("client.secret.expiration.time").asLong() - Instant.now().getEpochSecond();
            assertThat(expiresIn).isBetween(90L * 86400 - 300, 90L * 86400 + 300);

            KeycloakTestServer.adminCreate("/admin/realms/" + PLATFORM + "/clients/" + id + "/client-secret", Map.of());
            JsonNode rotated = KeycloakTestServer.adminRead("/admin/realms/" + PLATFORM + "/clients/" + id).get("attributes");
            assertThat(rotated.has("client.secret.rotated")).as("old secret kept for the overlap period").isTrue();
        } finally {
            KeycloakTestServer.adminDelete("/admin/realms/" + PLATFORM + "/clients/" + id);
        }
    }

    // ----- a minimal browser -----

    /**
     * Follows Keycloak's login pages with cookies, as a browser would; stops at the redirect back to the client.
     * Keeps cookies itself: Keycloak marks them {@code Secure}, which browsers still send to localhost over http but
     * Java's {@code CookieManager} does not.
     */
    private static final class Browser {
        private final HttpClient http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(java.time.Duration.ofSeconds(10)).build();
        private final Map<String, String> cookies = new java.util.LinkedHashMap<>();
        private final String redirectUri = KeycloakTestServer.issuer(PLATFORM) + "/account/";

        HttpResponse<String> signInWithPassword(String username, String password) throws Exception {
            byte[] verifier = new SecureRandom().generateSeed(32);
            String codeVerifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifier);
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(codeVerifier.getBytes(StandardCharsets.US_ASCII)));
            String auth = KeycloakTestServer.issuer(PLATFORM) + "/protocol/openid-connect/auth?" + form(Map.of(
                    "client_id", BROWSER_CLIENT, "redirect_uri", redirectUri, "response_type", "code", "scope", "openid",
                    "code_challenge", challenge, "code_challenge_method", "S256"));
            HttpResponse<String> loginPage = follow(send(HttpRequest.newBuilder(URI.create(auth)).GET()));
            assertThat(loginPage.statusCode()).as(loginPage.body()).isEqualTo(200);
            return submit(loginPage, Map.of("username", username, "password", password));
        }

        HttpResponse<String> submit(HttpResponse<String> page, Map<String, String> fields) throws Exception {
            Matcher action = FORM_ACTION.matcher(page.body());
            assertThat(action.find()).as("a form on the page").isTrue();
            return follow(send(HttpRequest.newBuilder(URI.create(unescape(action.group(1))))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form(fields)))));
        }

        /** Sends with the cookies Keycloak set so far (one realm, one host: name is enough), then keeps new ones. */
        private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
            request.timeout(java.time.Duration.ofSeconds(60));
            if (!cookies.isEmpty()) {
                request.header("Cookie", cookies.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                        .collect(Collectors.joining("; ")));
            }
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            for (String header : response.headers().allValues("Set-Cookie")) {
                String pair = header.split(";", 2)[0];
                int eq = pair.indexOf('=');
                String name = pair.substring(0, eq).trim();
                String value = pair.substring(eq + 1).trim();
                if (value.isEmpty() || header.contains("Max-Age=0")) {
                    cookies.remove(name);
                } else {
                    cookies.put(name, value);
                }
            }
            return response;
        }

        /** The authorization code if the response redirects back to the client with one, else {@code null}. */
        String codeIn(HttpResponse<String> response) {
            String location = response.headers().firstValue("Location").orElse("");
            if (response.statusCode() == 302 && location.startsWith(redirectUri)) {
                Matcher code = Pattern.compile("[?&#]code=([^&]+)").matcher(location);
                return code.find() ? code.group(1) : null;
            }
            return null;
        }

        /** Follows redirects inside Keycloak; a redirect to the client is returned as it is. */
        private HttpResponse<String> follow(HttpResponse<String> response) throws Exception {
            while (response.statusCode() == 302 || response.statusCode() == 303) {
                String location = response.headers().firstValue("Location").orElseThrow();
                if (location.startsWith(redirectUri)) {
                    return response;
                }
                response = send(HttpRequest.newBuilder(URI.create(location)).GET());
            }
            return response;
        }
    }

    // ----- helpers -----

    /** RFC 6238 TOTP, SHA-1, 6 digits, 30 s: Keycloak's key is the bytes of the {@code totpSecret} form field. */
    private static String totp(String secret) throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
        int offset = hash[hash.length - 1] & 0x0f;
        int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16) | ((hash[offset + 2] & 0xff) << 8)
                | (hash[offset + 3] & 0xff);
        return String.format("%06d", binary % 1_000_000);
    }

    /** Status, page title and form ids and input names of a response: enough to see which page it is. */
    private static String outline(HttpResponse<String> response) {
        Matcher title = Pattern.compile("<title>([^<]*)</title>").matcher(response.body());
        List<String> parts = new ArrayList<>(List.of("status " + response.statusCode(), title.find() ? title.group(1).trim() : "no title"));
        Matcher ids = Pattern.compile("<(?:form|input)[^>]*\\s(?:id|name)=\"([^\"]+)\"").matcher(response.body());
        while (ids.find()) {
            parts.add(ids.group(1));
        }
        response.headers().firstValue("Location").ifPresent(l -> parts.add("Location " + l.replaceAll("[?#].*", "")));
        return String.join(", ", parts);
    }

    private static String form(Map<String, String> fields) {
        return fields.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static String unescape(String html) {
        return html.replace("&amp;", "&").replace("&#61;", "=").replace("&quot;", "\"");
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array != null) {
            array.forEach(n -> out.add(n.asString()));
        }
        return out;
    }
}
