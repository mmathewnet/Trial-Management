package com.cip.controlplane.shared.security;

/**
 * Permissions of the control-plane API (spec 004 FR-004-1, plan section 8). Spec 004 extends this list.
 */
public enum Permission {

    TENANT_CREATE("tenant:create"),
    TENANT_READ("tenant:read"),
    TENANT_SUSPEND("tenant:suspend"),
    TENANT_REACTIVATE("tenant:reactivate"),
    DIRECTORY_READ("directory:read"),
    JOB_READ("job:read"),
    JOB_RETRY("job:retry"),
    MIGRATION_READ("migration:read"),
    MIGRATION_WRITE("migration:write"),
    IDENTITY_READ("identity:read"),
    /** Who am I ({@code GET /me}): every token of realm {@code platform}, whatever its roles or scopes (spec 010 D6). */
    SELF_READ("self:read"),
    IDENTITY_MANAGE("identity:manage");

    private final String code;

    Permission(String code) {
        this.code = code;
    }

    /** The code used as the granted authority and in logs, for example {@code tenant:read}. */
    public String code() {
        return code;
    }
}
