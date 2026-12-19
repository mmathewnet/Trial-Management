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
    private final Map<String, AuthenticationManager> managers = new ConcurrentHashMap<>();

    public KeycloakAuthenticationManagers(KeycloakIssuers issuers, SecurityProperties properties) {
        this.issuers = issuers;
        this.properties = properties;
    }

    /** Returns {@code null} for an untrusted issuer, which Spring Security answers with 401. */
    @Override
    public AuthenticationManager resolve(String issuer) {
        if (issuers.trustedRealm(issuer).isEmpty()) {
            // The issuer is caller-controlled text: it is not logged.
            LOG.warn("Token from an untrusted issuer refused");
            return null;
        }
        return managers.computeIfAbsent(issuer, this::create);
    }

    private AuthenticationManager create(String issuer) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(issuer + "/protocol/openid-connect/certs").build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(properties.clockSkew()), new JwtIssuerValidator(issuer)));
        JwtAuthenticationProvider provider = new JwtAuthenticationProvider(decoder);
        provider.setJwtAuthenticationConverter(this::toAuthentication);
        return provider::authenticate;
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
