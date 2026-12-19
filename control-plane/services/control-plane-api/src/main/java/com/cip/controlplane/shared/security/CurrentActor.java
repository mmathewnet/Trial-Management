package com.cip.controlplane.shared.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Resolves the {@link Actor} of the current request from its token. A Keycloak user token carries a session id
 * ({@code sid}) and names a person, so the actor is the user id; a client-credentials token has no session and
 * names a machine client, so the actor is the client id ({@code azp}).
 */
@Component
public class CurrentActor {

    private final KeycloakIssuers issuers;

    public CurrentActor(KeycloakIssuers issuers) {
        this.issuers = issuers;
    }

    public Actor get() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            return Actor.SYSTEM;
        }
        Jwt jwt = token.getToken();
        String realm = issuers.trustedRealm(jwt.getClaimAsString("iss")).orElse("unknown");
        String id = jwt.hasClaim("sid") ? "user:" + jwt.getSubject() : "client:" + jwt.getClaimAsString("azp");
        return new Actor(id, realm, remoteAddress());
    }

    private static String remoteAddress() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getRemoteAddr()
                : null;
    }
}
