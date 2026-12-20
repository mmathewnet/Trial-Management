package com.cip.controlplane.shared.security;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationManagerResolver;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * One authentication manager per trusted issuer. Each checks the signature against that realm's keys, the issuer
 * and the expiry, then turns the token into an authentication whose authorities are permission codes. Only
 * {@code platform}-realm tokens get permissions (spec 004 FR-004-3).
 */
@Component
public class KeycloakAuthenticationManagers implements AuthenticationManagerResolver<String> {

    private static final Logger LOG = LoggerFactory.getLogger(KeycloakAuthenticationManagers.class);

    private final KeycloakIssuers issuers;
    private final SecurityProperties properties;
    private final TenantRealmTrust tenantRealms;
    private final Map<String, AuthenticationManager> managers = new ConcurrentHashMap<>();

    public KeycloakAuthenticationManagers(KeycloakIssuers issuers, SecurityProperties properties,
            TenantRealmTrust tenantRealms) {
        this.issuers = issuers;
        this.properties = properties;
        this.tenantRealms = tenantRealms;
    }

    /** Returns {@code null} for an untrusted issuer, which Spring Security answers with 401. */
    @Override
    public AuthenticationManager resolve(String issuer) {
        var realm = issuers.trustedRealm(issuer);
        if (realm.isEmpty()) {
            // The issuer is caller-controlled text: it is not logged.
            LOG.warn("Token from an untrusted issuer refused");
            return null;
        }
        // A tenant realm counts only while its tenant is ACTIVE or SUSPENDED (spec 003 FR-003-4); checked on every request.
        if (!issuers.isPlatformRealm(issuer) && !tenantRealms.isTrusted(realm.get())) {
            LOG.warn("Token from the realm of an unknown or inactive tenant refused");
            return null;
        }
        return managers.computeIfAbsent(issuer, this::create);
    }

    private AuthenticationManager create(String issuer) {
        NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor(issuer + "/protocol/openid-connect/certs"));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(properties.clockSkew()), new JwtIssuerValidator(issuer)));
        JwtAuthenticationProvider provider = new JwtAuthenticationProvider(decoder);
        provider.setJwtAuthenticationConverter(this::toAuthentication);
        return provider::authenticate;
    }

    /** Keycloak must answer a key request within these (Nimbus' 500 ms default is too tight under load). */
    private static final int JWKS_CONNECT_TIMEOUT_MS = 2_000;
    private static final int JWKS_READ_TIMEOUT_MS = 5_000;
    private static final int JWKS_SIZE_LIMIT_BYTES = 512 * 1024;
    /** At most one key fetch per second per realm, so tokens with made-up key ids cannot flood Keycloak. */
    private static final long JWKS_MIN_REFRESH_INTERVAL_MS = 1_000;

    /**
     * Signature check with the realm's keys, cached for {@code jwksCache} (10 minutes) and fetched again when a key is
     * unknown (Keycloak rotated it). Expiry and issuer are checked by Spring's validators.
     */
    private com.nimbusds.jwt.proc.DefaultJWTProcessor<com.nimbusds.jose.proc.SecurityContext> processor(String jwksUrl) {
        try {
            com.nimbusds.jose.jwk.source.JWKSource<com.nimbusds.jose.proc.SecurityContext> keys =
                    com.nimbusds.jose.jwk.source.JWKSourceBuilder
                            .<com.nimbusds.jose.proc.SecurityContext>create(java.net.URI.create(jwksUrl).toURL(),
                                    new com.nimbusds.jose.util.DefaultResourceRetriever(JWKS_CONNECT_TIMEOUT_MS,
                                            JWKS_READ_TIMEOUT_MS, JWKS_SIZE_LIMIT_BYTES))
                            .cache(properties.jwksCache().toMillis(), JWKS_READ_TIMEOUT_MS)
                            .rateLimited(JWKS_MIN_REFRESH_INTERVAL_MS)
                            .build();
            var processor = new com.nimbusds.jwt.proc.DefaultJWTProcessor<com.nimbusds.jose.proc.SecurityContext>();
            processor.setJWSKeySelector(new com.nimbusds.jose.proc.JWSVerificationKeySelector<>(
                    com.nimbusds.jose.JWSAlgorithm.RS256, keys));
            processor.setJWTClaimsSetVerifier((claims, context) -> { });
            return processor;
        } catch (java.net.MalformedURLException e) {
            throw new IllegalStateException("Invalid JWKS URL", e);
        }
    }

    private JwtAuthenticationToken toAuthentication(Jwt jwt) {
        Set<Permission> permissions = issuers.isPlatformRealm(jwt.getClaimAsString("iss"))
                ? PermissionMap.permissionsFor(realmRoles(jwt), scopes(jwt))
                : Set.of();
        List<SimpleGrantedAuthority> authorities =
                permissions.stream().map(p -> new SimpleGrantedAuthority(p.code())).toList();
        return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
    }

    private static Collection<String> realmRoles(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !(realmAccess.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }
        return roles.stream().map(String::valueOf).toList();
    }

    private static Collection<String> scopes(Jwt jwt) {
        String scope = jwt.getClaimAsString("scope");
        return scope == null || scope.isBlank() ? List.of() : List.of(scope.trim().split("\\s+"));
    }
}
