package com.cip.controlplane.directory.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/**
 * {@link TenantTokenVerifier} against a local key server (spec 003 plan D8).
 *
 * <p>Spec 003, task T07: TS-003-32.
 */
class TenantTokenVerifierTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final UUID ACME = UUID.randomUUID();
    private static final UUID GLOBEX = UUID.randomUUID();

    private HttpServer keycloak;
    private RSAKey realmKey;
    private String base;
    private TenantTokenVerifier verifier;

    @BeforeEach
    void setUp() throws Exception {
        realmKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();
        keycloak = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        keycloak.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            boolean known = path.equals("/realms/t-acme-labs/protocol/openid-connect/certs")
                    || path.equals("/realms/t-globex/protocol/openid-connect/certs");
            byte[] body = (known ? new JWKSet(realmKey.toPublicJWK()).toString() : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(known ? 200 : 404, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        keycloak.start();
        base = "http://127.0.0.1:" + keycloak.getAddress().getPort();
        Map<String, TenantEntry> directory = Map.of(
                "acme-labs", entry(ACME, "acme-labs", "ACTIVE"),
                "globex", entry(GLOBEX, "globex", "SUSPENDED"),
                "new-labs", entry(UUID.randomUUID(), "new-labs", "PROVISIONING"));
        verifier = new TenantTokenVerifier(slug -> Optional.ofNullable(directory.get(slug)), URI.create(base),
                Duration.ofMinutes(10), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        keycloak.stop(0);
    }

    @Test
    @DisplayName("TS-003-32 a valid token of the request's tenant passes; a suspended tenant's too")
    void validTokenPasses() throws Exception {
        TenantTokenVerifier.VerifiedTenantToken verified = verifier.verify(token("acme-labs", ACME, c -> { }), "acme-labs");

        assertThat(verified.tenant().tenantId()).isEqualTo(ACME);
        assertThat(verified.subject()).isEqualTo("user-1");
        assertThat(verifier.verify(token("globex", GLOBEX, c -> { }), "globex").tenant().isSuspended()).isTrue();
    }

    @Test
    @DisplayName("TS-003-32 a token signed with another key → 401")
    void wrongSignature() throws Exception {
        RSAKey other = new RSAKeyGenerator(2048).keyID("realm-key").generate();
        assertRefused(sign(other, claims("acme-labs", ACME).build()), "acme-labs", "signature not valid");
    }

    @Test
    @DisplayName("TS-003-32 an expired token → 401 (30 s tolerance)")
    void expired() throws Exception {
        assertRefused(token("acme-labs", ACME, c -> c.expirationTime(Date.from(NOW.minusSeconds(31)))), "acme-labs",
                "token expired");
        verifier.verify(token("acme-labs", ACME, c -> c.expirationTime(Date.from(NOW.minusSeconds(29)))), "acme-labs");
    }

    @Test
    @DisplayName("TS-003-32 unknown issuer, another Keycloak's issuer, the platform realm → 401")
    void untrustedIssuer() throws Exception {
        assertRefused(sign(realmKey, claims("acme-labs", ACME).issuer("https://evil.example/realms/t-acme-labs").build()),
                "acme-labs", "issuer not trusted");
        assertRefused(sign(realmKey, claims("acme-labs", ACME).issuer(base + "/realms/platform").build()),
                "acme-labs", "issuer not trusted");
        assertRefused(sign(realmKey, claims("acme-labs", ACME).issuer(base + "/realms/t-Bad_Slug").build()),
                "acme-labs", "issuer not trusted");
    }

    @Test
    @DisplayName("TS-003-32 tenant A's token on tenant B's subdomain → 401")
    void otherTenant() throws Exception {
        assertRefused(token("acme-labs", ACME, c -> { }), "globex", "token of another tenant");
    }

    @Test
    @DisplayName("TS-003-32 tenant_id or tenant_slug not matching the tenant → 401")
    void claimMismatch() throws Exception {
        assertRefused(token("acme-labs", GLOBEX, c -> { }), "acme-labs", "tenant claim does not match");
        assertRefused(token("acme-labs", ACME, c -> c.claim("tenant_slug", "globex")), "acme-labs",
                "tenant claim does not match");
        assertRefused(token("acme-labs", ACME, c -> c.claim("tenant_id", null)), "acme-labs", "tenant claim does not match");
    }

    @Test
    @DisplayName("TS-003-32 unknown or not yet active tenant, missing or malformed token → 401")
    void otherRefusals() throws Exception {
        assertRefused(token("new-labs", UUID.randomUUID(), c -> { }), "new-labs", "tenant unknown or not active");
        assertRefused(token("gone-labs", UUID.randomUUID(), c -> { }), "gone-labs", "tenant unknown or not active");
        assertRefused(null, "acme-labs", "missing token or tenant");
        assertRefused("not.a.jwt", "acme-labs", "malformed token");
    }

    // ----- helpers -----

    private void assertRefused(String token, String slug, String check) {
        assertThatThrownBy(() -> verifier.verify(token, slug)).isInstanceOf(InvalidTenantTokenException.class)
                .hasMessage(check);
    }

    private String token(String slug, UUID tenantId, Consumer<JWTClaimsSet.Builder> change) throws JOSEException {
        JWTClaimsSet.Builder claims = claims(slug, tenantId);
        change.accept(claims);
        return sign(realmKey, claims.build());
    }

    private JWTClaimsSet.Builder claims(String slug, UUID tenantId) {
        return new JWTClaimsSet.Builder().issuer(base + "/realms/t-" + slug).subject("user-1")
                .issueTime(Date.from(NOW.minusSeconds(10))).expirationTime(Date.from(NOW.plusSeconds(290)))
                .claim("tenant_id", tenantId.toString()).claim("tenant_slug", slug);
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static TenantEntry entry(UUID id, String slug, String status) {
        return new TenantEntry(id, slug, status, "tenant_" + slug.replace('-', '_'), "tenant_x_rw", "t-" + slug);
    }
}
