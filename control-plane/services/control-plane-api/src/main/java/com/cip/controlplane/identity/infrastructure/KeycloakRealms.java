package com.cip.controlplane.identity.infrastructure;

import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Brings a tenant realm to the template (plan 003 D3, D5): one path for creating and for updating, so running it again
 * changes nothing and a realm changed by hand is put back (TS-003-10, TS-003-12).
 */
@Component
public class KeycloakRealms {

    private final KeycloakAdminClient keycloak;
    private final IdentityProperties properties;
    private final RealmTemplate template = new RealmTemplate();

    public KeycloakRealms(KeycloakAdminClient keycloak, IdentityProperties properties) {
        this.keycloak = keycloak;
        this.properties = properties;
    }

    public int templateVersion() {
        return RealmTemplate.VERSION;
    }

    /** Creates the realm if missing, then sets its settings, role, client scope with mappers, and client. */
    public void ensureRealm(RealmTemplate.Tenant tenant) {
        String realm = "/admin/realms/" + KeycloakAdminClient.seg(tenant.realm());
        if (keycloak.get(realm).isEmpty()) {
            keycloak.post("/admin/realms", Map.of("realm", tenant.realm(), "enabled", true));
            keycloak.refreshToken();
        }
        keycloak.put(realm, template.realm(tenant, properties.smtp()));
        ensureRole(realm);
        String scopeId = ensureClientScope(realm, tenant);
        ensureClient(realm, tenant, scopeId);
    }

    /** Whether the realm exists. */
    public boolean exists(String realmName) {
        return keycloak.get("/admin/realms/" + KeycloakAdminClient.seg(realmName)).isPresent();
    }

    private void ensureRole(String realm) {
        String role = template.roleName();
        if (keycloak.get(realm + "/roles/" + KeycloakAdminClient.seg(role)).isEmpty()) {
            keycloak.post(realm + "/roles", Map.of("name", role, "description", "Tenant administrator (spec 004)"));
        }
    }

    private String ensureClientScope(String realm, RealmTemplate.Tenant tenant) {
        String name = template.clientScopeName();
        String id = findByField(keycloak.get(realm + "/client-scopes").orElseThrow(), "name", name)
                .orElseGet(() -> keycloak.post(realm + "/client-scopes", template.clientScope()).orElseThrow());
        keycloak.put(realm + "/client-scopes/" + id, withId(template.clientScope(), id));
        String mappers = realm + "/client-scopes/" + id + "/protocol-mappers/models";
        JsonNode existing = keycloak.get(mappers).orElseThrow();
        for (Map<String, Object> mapper : template.mappers(tenant)) {
            Optional<String> mapperId = findByField(existing, "name", (String) mapper.get("name"));
            if (mapperId.isPresent()) {
                keycloak.put(mappers + "/" + mapperId.get(), withId(mapper, mapperId.get()));
            } else {
                keycloak.post(mappers, mapper);
            }
        }
        return id;
    }

    private void ensureClient(String realm, RealmTemplate.Tenant tenant, String scopeId) {
        String clientId = template.clientId();
        Map<String, Object> client = template.client(tenant, properties.tenantDomain());
        String id = findByField(keycloak.get(realm + "/clients?clientId=" + KeycloakAdminClient.seg(clientId)).orElseThrow(),
                "clientId", clientId)
                .orElseGet(() -> keycloak.post(realm + "/clients", client).orElseThrow());
        keycloak.put(realm + "/clients/" + id, withId(client, id));
        keycloak.put(realm + "/clients/" + id + "/default-client-scopes/" + scopeId, Map.of());
    }

    private static Optional<String> findByField(JsonNode list, String field, String value) {
        for (JsonNode item : list) {
            if (value.equals(item.path(field).asString())) {
                return Optional.of(item.get("id").asString());
            }
        }
        return Optional.empty();
    }

    private static Map<String, Object> withId(Map<String, Object> representation, String id) {
        Map<String, Object> copy = new java.util.LinkedHashMap<>(representation);
        copy.put("id", id);
        return copy;
    }
}
