package com.cip.controlplane.directory.client;

import java.net.MalformedURLException;
import java.net.URI;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

/**
 * Checks a tenant user's access token in a data-plane service (spec 003 FR-003-4, plan D8, AC-003-2).
 *
 * <p>A token passes only if all of these hold, otherwise {@link InvalidTenantTokenException} (answer 401):
 * <ol>
 * <li>its issuer is {@code <keycloak>/realms/t-<slug>} on the configured Keycloak;
 * <li>that slug is the tenant of the request (taken by the caller from the subdomain, never from the token);
 * <li>the directory knows the tenant and it is {@code ACTIVE} or {@code SUSPENDED};
 * <li>the signature matches the realm's keys (fetched from its JWKS, cached for {@link #DEFAULT_JWKS_CACHE});
 * <li>it has not expired (with {@link #CLOCK_SKEW} tolerance);
 * <li>its {@code tenant_id} and {@code tenant_slug} claims are those of the directory entry.
 * </ol>
 * Plain Java (no Spring), thread-safe; one instance per service.
 */
public class TenantTokenVerifier {

    public static final Duration DEFAULT_JWKS_CACHE = Duration.ofMinutes(10);
    static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    private static final Pattern SLUG = Pattern.compile("[a-z][a-z0-9-]{2,30}");
    private static final int CONNECT_TIMEOUT_MS = 2_000;
    private static final int READ_TIMEOUT_MS = 5_000;
    private static final int SIZE_LIMIT_BYTES = 512 * 1024;
    /** At most one key fetch per second per realm, so tokens with made-up key ids cannot flood Keycloak. */
    private static final long MIN_REFRESH_INTERVAL_MS = 1_000;

    private final Function<String, Optional<TenantEntry>> directory;
    private final String realmsPrefix;
    private final Duration jwksCache;
    private final Clock clock;
    private final Map<String, DefaultJWTProcessor<SecurityContext>> processors = new ConcurrentHashMap<>();

    public TenantTokenVerifier(TenantDirectory directory, URI keycloakUrl) {
        this(directory, keycloakUrl, DEFAULT_JWKS_CACHE, Clock.systemUTC());
    }

    /**
     * @param keycloakUrl base URL of Keycloak as it appears in token issuers, for example {@code https://id.cip.example}
     */
    public TenantTokenVerifier(TenantDirectory directory, URI keycloakUrl, Duration jwksCache, Clock clock) {
        this(directory::find, keycloakUrl, jwksCache, clock);
    }

    /** For tests: the directory lookup as a function. */
    TenantTokenVerifier(Function<String, Optional<TenantEntry>> directory, URI keycloakUrl, Duration jwksCache,
            Clock clock) {
        String base = keycloakUrl.toString();
        this.directory = directory;
        this.realmsPrefix = (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + "/realms/t-";
        this.jwksCache = jwksCache;
        this.clock = clock;
    }

    /**
     * Verifies {@code token} for a request to tenant {@code requestSlug}.
     *
     * @return the tenant and the token's subject
     * @throws InvalidTenantTokenException if the token must not be accepted; its message names the failed check only
     * @throws TenantDirectoryUnavailableException if the directory cannot be asked and nothing is cached
     */
    public VerifiedTenantToken verify(String token, String requestSlug) {
        if (token == null || token.isBlank() || requestSlug == null) {
            throw new InvalidTenantTokenException("missing token or tenant");
        }
        SignedJWT jwt;
        String issuer;
        try {
            jwt = SignedJWT.parse(token);
            issuer = jwt.getJWTClaimsSet().getIssuer();
        } catch (ParseException e) {
            throw new InvalidTenantTokenException("malformed token");
        }
        String slug = slugOf(issuer).orElseThrow(() -> new InvalidTenantTokenException("issuer not trusted"));
        if (!slug.equals(requestSlug)) {
            throw new InvalidTenantTokenException("token of another tenant");
        }
        TenantEntry tenant = directory.apply(slug)
                .filter(t -> t.isActive() || t.isSuspended())
                .orElseThrow(() -> new InvalidTenantTokenException("tenant unknown or not active"));

        JWTClaimsSet claims;
        try {
            claims = processor(issuer).process(jwt, null);
        } catch (BadJOSEException | JOSEException e) {
            throw new InvalidTenantTokenException("signature not valid");
        }
        Date expiry = claims.getExpirationTime();
        if (expiry == null || clock.instant().isAfter(expiry.toInstant().plus(CLOCK_SKEW))) {
            throw new InvalidTenantTokenException("token expired");
        }
        Object tenantId = claims.getClaim("tenant_id");
        if (tenantId == null || !tenant.tenantId().toString().equals(tenantId.toString())
                || !slug.equals(claims.getClaim("tenant_slug"))) {
            throw new InvalidTenantTokenException("tenant claim does not match");
        }
        return new VerifiedTenantToken(tenant, claims.getSubject(), expiry.toInstant());
    }

    private Optional<String> slugOf(String issuer) {
        if (issuer == null || !issuer.startsWith(realmsPrefix)) {
            return Optional.empty();
        }
        String slug = issuer.substring(realmsPrefix.length());
        return SLUG.matcher(slug).matches() ? Optional.of(slug) : Optional.empty();
    }

    /** Signature only: expiry and claims are checked above with this class's clock. */
    private DefaultJWTProcessor<SecurityContext> processor(String issuer) {
        return processors.computeIfAbsent(issuer, iss -> {
            try {
                JWKSource<SecurityContext> keys = JWKSourceBuilder
                        .<SecurityContext>create(URI.create(iss + "/protocol/openid-connect/certs").toURL(),
                                new DefaultResourceRetriever(CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, SIZE_LIMIT_BYTES))
                        .cache(jwksCache.toMillis(), READ_TIMEOUT_MS)
                        .rateLimited(MIN_REFRESH_INTERVAL_MS)
                        .build();
                DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
                processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, keys));
                processor.setJWTClaimsSetVerifier((claims, context) -> { });
                return processor;
            } catch (MalformedURLException e) {
                throw new IllegalStateException("Invalid Keycloak URL", e);
            }
        });
    }

    /** A token that passed: its tenant, subject ({@code sub}) and expiry. */
    public record VerifiedTenantToken(TenantEntry tenant, String subject, Instant expiresAt) {
    }
}
