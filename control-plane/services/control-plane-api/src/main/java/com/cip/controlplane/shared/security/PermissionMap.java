package com.cip.controlplane.shared.security;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Fixed mapping from {@code platform}-realm roles and client scopes to permissions (spec 004 FR-004-1, plan
 * section 8). Tokens from any other realm get no permission at all.
 */
public final class PermissionMap {

    /** Realm roles of realm {@code platform} (names decided 19 Dec 2026). */
    static final Map<String, Set<Permission>> ROLES = Map.of(
            "platform-admin", EnumSet.of(Permission.TENANT_CREATE, Permission.TENANT_READ,
                    Permission.TENANT_SUSPEND, Permission.TENANT_REACTIVATE, Permission.JOB_READ, Permission.JOB_RETRY,
                    Permission.MIGRATION_READ, Permission.MIGRATION_WRITE, Permission.IDENTITY_READ,
                    Permission.IDENTITY_MANAGE),
            // identity:read is for operators only, never a machine client's scope (decided 20 Dec 2026, TS-003-37).
            "platform-support", EnumSet.of(Permission.TENANT_READ, Permission.JOB_READ, Permission.MIGRATION_READ,
                    Permission.IDENTITY_READ));

    /** Client scopes of the machine clients {@code crm-writer}, {@code crm-reader} and {@code dp-service}. */
    static final Map<String, Set<Permission>> SCOPES = Map.of(
            "tenants:write", EnumSet.of(Permission.TENANT_CREATE),
            "tenants:read", EnumSet.of(Permission.TENANT_READ),
            "directory:read", EnumSet.of(Permission.DIRECTORY_READ));

    private PermissionMap() {
    }

    /** Platform roles known to this service, in a fixed order. */
    public static java.util.List<String> knownRoles(Collection<String> roles) {
        return roles.stream().filter(ROLES::containsKey).sorted().toList();
    }

    /** The permissions of a {@code platform}-realm token; always includes {@link Permission#SELF_READ}. */
    public static Set<Permission> permissionsFor(Collection<String> roles, Collection<String> scopes) {
        Set<Permission> permissions = EnumSet.of(Permission.SELF_READ);
        roles.forEach(role -> permissions.addAll(ROLES.getOrDefault(role, Set.of())));
        scopes.forEach(scope -> permissions.addAll(SCOPES.getOrDefault(scope, Set.of())));
        return permissions;
    }
}
