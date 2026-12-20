package com.cip.controlplane.identity.infrastructure;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.cip.controlplane.identity.application.RealmAdministration;
import com.cip.controlplane.identity.application.TenantRealm;

import tools.jackson.databind.JsonNode;

/** {@link RealmAdministration} through the Keycloak Admin API as {@code cp-identity} (plan 003 D2-D5). */
@Component
class KeycloakRealmAdministration implements RealmAdministration {

    /** FR-003-2: the invite link is valid 72 hours. */
    static final int INVITE_LIFESPAN_SECONDS = 72 * 3600;
    static final int RESET_LIFESPAN_SECONDS = 24 * 3600;

    private final KeycloakAdminClient keycloak;
    private final KeycloakRealms realms;
    private final IdentityProperties properties;
    private final RealmTemplate template = new RealmTemplate();

    KeycloakRealmAdministration(KeycloakAdminClient keycloak, KeycloakRealms realms, IdentityProperties properties) {
        this.keycloak = keycloak;
        this.realms = realms;
        this.properties = properties;
    }

    @Override
    public int templateVersion() {
        return RealmTemplate.VERSION;
    }

    @Override
    public boolean realmExists(String realm) {
        return realms.exists(realm);
    }

    @Override
    public boolean ensureRealm(TenantRealm tenant) {
        boolean existed = realms.exists(tenant.realm());
        realms.ensureRealm(new RealmTemplate.Tenant(tenant.tenantId(), tenant.slug(), tenant.realm(), tenant.displayName()));
        return !existed;
    }

    @Override
    public Optional<String> findUserByEmail(String realm, String email) {
        JsonNode users = keycloak.get(users(realm) + "?exact=true&email=" + KeycloakAdminClient.seg(email)).orElseThrow();
        for (JsonNode user : users) {
            if (email.equalsIgnoreCase(user.path("email").asString())) {
                return Optional.of(user.get("id").asString());
            }
        }
        return Optional.empty();
    }

    @Override
    public String createUser(String realm, String email) {
        return keycloak.post(users(realm), Map.of("username", email, "email", email, "emailVerified", true, "enabled", true,
                "requiredActions", List.of("UPDATE_PASSWORD"))).orElseThrow();
    }

    @Override
    public void grantTenantAdmin(String realm, String userId) {
        String role = template.roleName();
        JsonNode representation = keycloak.get(realmPath(realm) + "/roles/" + KeycloakAdminClient.seg(role)).orElseThrow();
        keycloak.post(users(realm) + "/" + userId + "/role-mappings/realm", List.of(representation));
    }

    @Override
    public boolean userExists(String realm, String userId) {
        return keycloak.get(users(realm) + "/" + KeycloakAdminClient.seg(userId)).isPresent();
    }

    @Override
    public boolean hasPassword(String realm, String userId) {
        for (JsonNode credential : keycloak.get(users(realm) + "/" + userId + "/credentials").orElseThrow()) {
            if ("password".equals(credential.path("type").asString())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void sendInvite(TenantRealm tenant, String userId) {
        sendActions(tenant, userId, INVITE_LIFESPAN_SECONDS);
    }

    @Override
    public void sendPasswordReset(TenantRealm tenant, String userId) {
        sendActions(tenant, userId, RESET_LIFESPAN_SECONDS);
    }

    /** Keycloak "execute actions" email: a one-time link to set a password, back to the tenant's app afterwards. */
    private void sendActions(TenantRealm tenant, String userId, int lifespanSeconds) {
        String redirect = "https://" + tenant.slug() + "." + properties.tenantDomain() + "/";
        keycloak.put(users(tenant.realm()) + "/" + userId + "/execute-actions-email?lifespan=" + lifespanSeconds
                + "&client_id=" + KeycloakAdminClient.seg(template.clientId())
                + "&redirect_uri=" + KeycloakAdminClient.seg(redirect), List.of("UPDATE_PASSWORD"));
    }

    private static String realmPath(String realm) {
        return "/admin/realms/" + KeycloakAdminClient.seg(realm);
    }

    private static String users(String realm) {
        return realmPath(realm) + "/users";
    }
}
