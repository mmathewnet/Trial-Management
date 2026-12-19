package com.cip.controlplane.tenant.domain;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * A tenant's immutable short name (FR-001-1, FR-001-2) and the infrastructure names derived from
 * it (ADR-009). Derived names are computed here and nowhere else.
 *
 * @param value the slug, e.g. {@code acme-labs}
 */
public record Slug(String value) {

    /** Reserved names of FR-001-2. */
    public static final Set<String> RESERVED =
        Set.of("platform", "admin", "api", "www", "app", "control", "public", "keycloak");

    /** 3-31 characters: lowercase letter first, then lowercase letters, digits or single inner hyphens. */
    private static final Pattern FORMAT = Pattern.compile("^[a-z](?:[a-z0-9]|-(?=[a-z0-9])){2,30}$");

    /** Database identifier rule of constitution Article 1.4; a guard on every derived database name. */
    private static final Pattern DB_IDENTIFIER = Pattern.compile("^[a-z][a-z0-9_]{2,40}$");

    private static final String SCHEMA_PREFIX = "tenant_";
    private static final String ROLE_SUFFIX = "_rw";
    private static final String REALM_PREFIX = "t-";

    public Slug {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new InvalidSlugException(InvalidSlugException.Reason.INVALID_FORMAT,
                "Slug must be 3-31 characters: a lowercase letter, then lowercase letters, digits or single hyphens, "
                    + "not ending with a hyphen");
        }
        if (RESERVED.contains(value)) {
            throw new InvalidSlugException(InvalidSlugException.Reason.RESERVED, "Slug is reserved");
        }
    }

    public static Slug of(String value) {
        return new Slug(value);
    }

    /** PostgreSQL schema: {@code tenant_} + slug with hyphens as underscores (ADR-009). */
    public String schemaName() {
        return checkedIdentifier(SCHEMA_PREFIX + value.replace('-', '_'));
    }

    /** Per-tenant non-login database role (ADR-009). */
    public String dbRole() {
        return checkedIdentifier(schemaName() + ROLE_SUFFIX);
    }

    /** Keycloak realm (spec 003). */
    public String realmName() {
        return REALM_PREFIX + value;
    }

    /** Subdomain under the product domain (spec 007). */
    public String subdomain() {
        return value;
    }

    private static String checkedIdentifier(String identifier) {
        if (!DB_IDENTIFIER.matcher(identifier).matches()) {
            // Unreachable while the slug rules hold; guards against a future rule change.
            throw new IllegalStateException("Derived database identifier breaks the identifier rule");
        }
        return identifier;
    }

    @Override
    public String toString() {
        return value;
    }
}
