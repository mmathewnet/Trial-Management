package com.cip.controlplane.shared.security;

import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Decides which token issuers are trusted (ADR-011): only realms of our own Keycloak, and only the platform realm
 * or a tenant realm {@code t-<slug>}. Every other issuer, including Keycloak's {@code master} realm, is refused.
 *
 * <p>Spec 003 (FR-003-4) narrows tenant realms to those of known {@code ACTIVE} tenants.
 */
@Component
public class KeycloakIssuers {

    /** Tenant realm names follow the slug rule (FR-001-1); kept here because shared code may not use tenant.domain. */
    private static final Pattern TENANT_REALM = Pattern.compile("t-[a-z][a-z0-9-]{2,30}");

    private final String realmsPrefix;
    private final String platformRealm;

    public KeycloakIssuers(SecurityProperties properties) {
        this.realmsPrefix = properties.keycloakUrl() + "/realms/";
        this.platformRealm = properties.platformRealm();
    }

    /** The realm of a trusted issuer, or empty if the issuer is not trusted. */
    public Optional<String> trustedRealm(String issuer) {
        if (issuer == null || !issuer.startsWith(realmsPrefix)) {
            return Optional.empty();
        }
        String realm = issuer.substring(realmsPrefix.length());
        return realm.equals(platformRealm) || TENANT_REALM.matcher(realm).matches() ? Optional.of(realm) : Optional.empty();
    }

    public boolean isPlatformRealm(String issuer) {
        return trustedRealm(issuer).filter(platformRealm::equals).isPresent();
    }
}
