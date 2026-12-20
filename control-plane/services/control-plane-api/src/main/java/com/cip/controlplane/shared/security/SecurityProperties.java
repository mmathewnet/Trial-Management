package com.cip.controlplane.shared.security;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Token validation settings.
 *
 * @param keycloakUrl   base URL of Keycloak as it appears in token issuers, for example {@code https://id.cip.example}
 * @param platformRealm the operators' realm, whose tokens alone may call the Platform API
 * @param clockSkew     tolerance when checking token expiry
 * @param tenantRealmCache how long the answer "is this tenant realm trusted" is reused (spec 003 plan D7)
 * @param jwksCache     how long a realm's signing keys are reused before they are fetched again (plan D7)
 */
@ConfigurationProperties("cp.security")
public record SecurityProperties(
        String keycloakUrl,
        @DefaultValue("platform") String platformRealm,
        @DefaultValue("30s") Duration clockSkew,
        @DefaultValue("60s") Duration tenantRealmCache,
        @DefaultValue("10m") Duration jwksCache) {

    public SecurityProperties {
        if (keycloakUrl == null || keycloakUrl.isBlank()) {
            throw new IllegalArgumentException("cp.security.keycloak-url is required");
        }
        keycloakUrl = keycloakUrl.endsWith("/") ? keycloakUrl.substring(0, keycloakUrl.length() - 1) : keycloakUrl;
    }
}
