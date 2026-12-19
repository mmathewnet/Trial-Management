package com.cip.controlplane.provisioning.domain;

import java.util.regex.Pattern;

/**
 * Database identifiers for tenant schemas and roles (constitution 1.4, ADR-009). Every name used in DDL is
 * re-validated here and quoted; no other identifier is ever built.
 */
public final class SchemaIdentifiers {

    private static final Pattern IDENTIFIER = Pattern.compile("^[a-z][a-z0-9_]{2,40}$");

    private SchemaIdentifiers() {
    }

    /** The name, if it matches the identifier rule; otherwise {@link IllegalArgumentException}. */
    public static String require(String name) {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("Not a valid tenant identifier");
        }
        return name;
    }

    /** The validated name in double quotes, for DDL. */
    public static String quoted(String name) {
        return "\"" + require(name) + "\"";
    }
}
