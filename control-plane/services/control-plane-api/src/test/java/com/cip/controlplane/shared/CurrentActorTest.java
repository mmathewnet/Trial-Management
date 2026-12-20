package com.cip.controlplane.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.cip.controlplane.shared.security.Actor;
import com.cip.controlplane.shared.security.CurrentActor;
import com.cip.controlplane.shared.security.KeycloakIssuers;
import com.cip.controlplane.shared.security.SecurityProperties;

/**
 * Who an audit event names (spec 009 FR-009-1): a user by Keycloak id, a machine client by client id, background
 * work as {@code system}. Claim sets mirror real Keycloak 26 tokens: user tokens carry a session id ({@code sid}),
 * client-credentials tokens do not.
 *
 * <p>Spec 001, task T08.
 */
class CurrentActorTest {

    private static final String KEYCLOAK = "http://keycloak.test";
    private final CurrentActor currentActor =
            new CurrentActor(new KeycloakIssuers(new SecurityProperties(KEYCLOAK, "platform", null, null, null)));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("T08 a user is named by Keycloak user id and realm")
    void user() {
        authenticate(Map.of("sub", "1b6f0c1e-user", "sid", "session-1", "azp", "cp-admin-portal"));

        assertThat(currentActor.get()).isEqualTo(new Actor("user:1b6f0c1e-user", "platform", null));
    }

    @Test
    @DisplayName("T08 a machine client is named by client id")
    void client() {
        authenticate(Map.of("sub", "service-account-uuid", "azp", "crm-writer"));

        assertThat(currentActor.get()).isEqualTo(new Actor("client:crm-writer", "platform", null));
    }

    @Test
    @DisplayName("T08 work without a caller is done by system")
    void system() {
        assertThat(currentActor.get()).isEqualTo(Actor.SYSTEM);
    }

    @Test
    @DisplayName("T08 the caller's IP address is recorded during a request")
    void ipAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.7");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        authenticate(Map.of("sub", "u1", "sid", "s1", "azp", "cp-admin-portal"));

        assertThat(currentActor.get().ip()).isEqualTo("203.0.113.7");
    }

    private static void authenticate(Map<String, Object> claims) {
        Jwt.Builder jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .issuer(KEYCLOAK + "/realms/platform")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        claims.forEach(jwt::claim);
        Jwt built = jwt.build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(built, List.of(), built.getSubject()));
    }
}
