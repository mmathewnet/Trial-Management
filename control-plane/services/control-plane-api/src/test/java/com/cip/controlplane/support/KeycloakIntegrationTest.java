package com.cip.controlplane.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for Spring tests that need real tokens: PostgreSQL plus a Keycloak container with realm
 * {@code platform} (test spec section 2).
 *
 * <p>Spec 001, task T07.
 */
public abstract class KeycloakIntegrationTest extends PostgresIntegrationTest {

    @DynamicPropertySource
    static void keycloakProperties(DynamicPropertyRegistry registry) {
        registry.add("cp.security.keycloak-url", KeycloakTestServer::url);
        // No tolerance, so the expiry test does not have to wait out the production skew.
        registry.add("cp.security.clock-skew", () -> "0s");
        registry.add("cp.health.keycloak.enabled", () -> "true");
        // Spec 003: the control plane's Keycloak admin user and the test SMTP server (Mailpit on the test network).
        registry.add("cp.identity.admin-username", () -> KeycloakTestServer.IDENTITY_USER);
        registry.add("cp.identity.admin-password", KeycloakTestServer::identityPassword);
        registry.add("cp.identity.smtp.host", () -> MailpitTestServer.SMTP_HOST);
        registry.add("cp.identity.smtp.port", () -> String.valueOf(MailpitTestServer.SMTP_PORT));
    }
}
