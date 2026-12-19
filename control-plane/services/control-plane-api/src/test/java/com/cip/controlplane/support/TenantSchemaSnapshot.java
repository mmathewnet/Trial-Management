package com.cip.controlplane.support;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Everything provisioning produces for one tenant, for comparing a retried or repeated run with a clean one
 * (test spec 002 section 2): schema objects, owners, grants, default privileges, role membership, Liquibase
 * changelog and the tenant's control rows.
 */
public final class TenantSchemaSnapshot {

    private TenantSchemaSnapshot() {
    }

    public static Map<String, Object> of(UUID tenantId, String schema, String role) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("schemaOwner", TestDb.rows("SELECT nspowner::regrole::text AS o, nspacl::text AS acl FROM pg_namespace WHERE nspname = '" + schema + "'"));
        s.put("columns", TestDb.rows("SELECT table_name, column_name, data_type FROM information_schema.columns "
                + "WHERE table_schema = '" + schema + "' ORDER BY table_name, column_name"));
        s.put("tableOwners", TestDb.rows("SELECT tablename, tableowner FROM pg_tables WHERE schemaname = '" + schema + "' ORDER BY 1"));
        s.put("grants", TestDb.rows("SELECT grantee, table_name, privilege_type FROM information_schema.role_table_grants "
                + "WHERE table_schema = '" + schema + "' ORDER BY 1, 2, 3"));
        s.put("defaultAcl", TestDb.rows("SELECT d.defaclobjtype, d.defaclacl::text AS acl FROM pg_default_acl d "
                + "JOIN pg_namespace n ON n.oid = d.defaclnamespace WHERE n.nspname = '" + schema + "' ORDER BY 1"));
        s.put("role", TestDb.rows("SELECT rolcanlogin, rolinherit FROM pg_roles WHERE rolname = '" + role + "'"));
        s.put("membership", TestDb.rows("SELECT u.rolname, m.inherit_option, m.set_option FROM pg_auth_members m "
                + "JOIN pg_roles r ON r.oid = m.roleid JOIN pg_roles u ON u.oid = m.member WHERE r.rolname = '" + role + "' ORDER BY 1"));
        boolean hasChangelog = Boolean.TRUE.equals(TestDb.value("SELECT to_regclass('" + schema + ".databasechangelog') IS NOT NULL"));
        s.put("changelog", hasChangelog ? TestDb.rows("SELECT id, tag FROM " + schema + ".databasechangelog ORDER BY orderexecuted") : "none");
        boolean hasInfo = Boolean.TRUE.equals(TestDb.value("SELECT to_regclass('" + schema + ".tenant_schema_info') IS NOT NULL"));
        s.put("schemaInfoRows", hasInfo ? TestDb.count(schema + ".tenant_schema_info") : "none");
        s.put("tenant", TestDb.rows("SELECT status FROM control.tenants WHERE id = '" + tenantId + "'"));
        s.put("history", TestDb.count("control.tenant_status_history WHERE tenant_id = '" + tenantId + "'"));
        s.put("version", TestDb.rows("SELECT version, status FROM control.tenant_schema_versions WHERE tenant_id = '" + tenantId + "'"));
        return s;
    }
}
