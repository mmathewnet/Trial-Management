package com.cip.controlplane.identity.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Keycloak administration and tenant realm settings (spec 003, plan D2, D3, D4).
 *
 * @param adminRealm        realm of the admin user ({@code master})
 * @param adminUsername     the control plane's admin user, role {@code create-realm} only; signs in through
 *                          {@code admin-cli} (Keycloak 26 refuses client-credentials tokens on its Admin API)
 * @param adminPassword     from Vault (local: {@code .env})
 * @param tenantDomain      tenants live at {@code <slug>.<tenantDomain>} (redirect URIs of {@code data-plane-web})
 * @param smtp              the mail server tenant realms send invites and password resets through
 */
@ConfigurationProperties("cp.identity")
public record IdentityProperties(
        @DefaultValue("master") String adminRealm,
        String adminUsername,
        String adminPassword,
        String tenantDomain,
        Smtp smtp) {

    /** SMTP settings copied into each tenant realm. Password optional (none for Mailpit). */
    public record Smtp(String host, @DefaultValue("25") int port, String from, @DefaultValue("CTMS") String fromName,
            String username, String password, @DefaultValue("false") boolean starttls, @DefaultValue("false") boolean ssl) {

        @Override
        public String toString() {
            return "Smtp[host=" + host + ", port=" + port + ", from=" + from + "]";
        }
    }

    @Override
    public String toString() {
        return "IdentityProperties[adminRealm=" + adminRealm + ", adminUsername=" + adminUsername + ", tenantDomain="
                + tenantDomain + ", smtp=" + smtp + "]";
    }
}
