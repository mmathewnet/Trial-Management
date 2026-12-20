package com.cip.controlplane.identity.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tenant realm template (plan 003 D3): read once from {@code identity/realm-template-v<N>.json} and rendered per
 * tenant into Keycloak Admin API representations. Values that differ per tenant are set in code, never by text
 * replacement, so no tenant data can change the structure.
 */
public final class RealmTemplate {

    public static final int VERSION = 1;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JsonNode template;

    public RealmTemplate() {
        try (InputStream in = RealmTemplate.class.getClassLoader().getResourceAsStream("identity/realm-template-v" + VERSION + ".json")) {
            if (in == null) {
                throw new IllegalStateException("Realm template v" + VERSION + " not found");
            }
            this.template = JSON.readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One tenant's values. */
    public record Tenant(UUID tenantId, String slug, String realm, String displayName) {
    }

    /** Realm-level settings: the template's plus name, display name and SMTP. */
    public Map<String, Object> realm(Tenant tenant, IdentityProperties.Smtp smtp) {
        Map<String, Object> realm = toMap(template.get("realm"));
        realm.put("realm", tenant.realm());
        realm.put("displayName", tenant.displayName());
        Map<String, Object> mail = new LinkedHashMap<>();
        mail.put("host", smtp.host());
        mail.put("port", String.valueOf(smtp.port()));
        mail.put("from", smtp.from());
        mail.put("fromDisplayName", smtp.fromName());
        mail.put("starttls", String.valueOf(smtp.starttls()));
        mail.put("ssl", String.valueOf(smtp.ssl()));
        boolean auth = smtp.username() != null && !smtp.username().isBlank();
        mail.put("auth", String.valueOf(auth));
        if (auth) {
            mail.put("user", smtp.username());
            mail.put("password", smtp.password());
        }
        realm.put("smtpServer", mail);
        return realm;
    }

    public String roleName() {
        return template.get("role").asString();
    }

    public String clientId() {
        return template.get("client").get("clientId").asString();
    }

    public String clientScopeName() {
        return template.get("clientScope").get("name").asString();
    }

    /** The client {@code data-plane-web}: public, standard flow with PKCE S256, redirects to the tenant's subdomain only. */
    public Map<String, Object> client(Tenant tenant, String tenantDomain) {
        Map<String, Object> client = toMap(template.get("client"));
        String origin = "https://" + tenant.slug() + "." + tenantDomain;
        client.put("redirectUris", List.of(origin + "/*"));
        client.put("webOrigins", List.of(origin));
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("pkce.code.challenge.method", "S256");
        attributes.put("post.logout.redirect.uris", origin + "/*");
        client.put("attributes", attributes);
        return client;
    }

    /** The client scope {@code tenant} without its mappers. */
    public Map<String, Object> clientScope() {
        Map<String, Object> scope = toMap(template.get("clientScope"));
        scope.put("protocol", "openid-connect");
        scope.put("attributes", Map.of("include.in.token.scope", "false", "display.on.consent.screen", "false"));
        return scope;
    }

    /** Mappers of the scope: hard-coded {@code tenant_id} and {@code tenant_slug}, realm roles as the flat claim {@code roles}. */
    public List<Map<String, Object>> mappers(Tenant tenant) {
        List<Map<String, Object>> mappers = new ArrayList<>();
        mappers.add(hardcoded("tenant_id", tenant.tenantId().toString()));
        mappers.add(hardcoded("tenant_slug", tenant.slug()));
        mappers.add(Map.of("name", "roles", "protocol", "openid-connect", "protocolMapper", "oidc-usermodel-realm-role-mapper",
                "config", Map.of("claim.name", "roles", "jsonType.label", "String", "multivalued", "true",
                        "access.token.claim", "true", "id.token.claim", "false", "introspection.token.claim", "true")));
        return mappers;
    }

    private static Map<String, Object> hardcoded(String claim, String value) {
        return Map.of("name", claim, "protocol", "openid-connect", "protocolMapper", "oidc-hardcoded-claim-mapper",
                "config", Map.of("claim.name", claim, "claim.value", value, "jsonType.label", "String",
                        "access.token.claim", "true", "id.token.claim", "true", "introspection.token.claim", "true",
                        "userinfo.token.claim", "true"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMap(JsonNode node) {
        Map<String, Object> map = JSON.convertValue(node, LinkedHashMap.class);
        map.remove("_comment");
        return map;
    }
}
