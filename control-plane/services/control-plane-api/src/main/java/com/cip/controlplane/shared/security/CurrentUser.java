package com.cip.controlplane.shared.security;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

/**
 * Who the caller is, for the console (spec 010 plan D6): subject, display name, its platform roles and the
 * permission codes this service granted it. The console shows actions from these permissions; the API still checks
 * every call.
 */
@Service
public class CurrentUser {

    /**
     * @param name        display name of a person ({@code name}, else {@code preferred_username}); {@code null} for a
     *                    machine client
     * @param clientId    the machine client's id ({@code azp}); {@code null} for a person
     * @param roles       platform roles known to this service, sorted
     * @param permissions permission codes, sorted
     */
    public record Me(String subject, String name, String clientId, List<String> roles, List<String> permissions) {
    }

    public Me get() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            throw new IllegalStateException("No token in the security context");
        }
        Jwt jwt = token.getToken();
        boolean person = jwt.hasClaim("sid");
        String name = person ? firstPresent(jwt.getClaimAsString("name"), jwt.getClaimAsString("preferred_username")) : null;
        List<String> permissions = token.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList();
        return new Me(jwt.getSubject(), name, person ? null : jwt.getClaimAsString("azp"),
                PermissionMap.knownRoles(KeycloakAuthenticationManagers.realmRoles(jwt)), permissions);
    }

    private static String firstPresent(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }
}
