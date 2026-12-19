package com.cip.controlplane.migration;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.provisioning.application.TenantDdl;
import com.cip.controlplane.provisioning.application.TenantSchemaVersions;
import com.cip.controlplane.support.TestDb;

/**
 * Tenants at tenant version 1 with their schema, role and grants, created directly rather than through a provisioning
 * job, so a running worker does not provision them to a newer test version first.
 */
final class TenantSeeder {

    private final TenantDdl ddl;
    private final SchemaMigrator migrator;
    private final TenantSchemaVersions versions;

    TenantSeeder(TenantDdl ddl, SchemaMigrator migrator, TenantSchemaVersions versions) {
        this.ddl = ddl;
        this.migrator = migrator;
        this.versions = versions;
    }

    List<UUID> seed(String prefix, int count, String status) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String slug = prefix + "-" + (char) ('a' + i) + "x";
            String schema = "tenant_" + slug.replace('-', '_');
            UUID id = UUID.randomUUID();
            TestDb.execute("INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, "
                    + "schema_name, db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('" + id + "', '"
                    + slug + "', 'Wave', 'growth', 'w@example.test', '" + status + "', '" + schema + "', '" + schema + "_rw', 't-"
                    + slug + "', '" + slug + "', clock_timestamp(), 'test', now())");
            ddl.createSchema(schema);
            ddl.createRoleAndGrants(schema, schema + "_rw");
            migrator.migrate(schema, 1);
            ddl.protectChangelog(schema, schema + "_rw");
            versions.recordCurrent(id, 1, null);
            ids.add(id);
        }
        return ids;
    }
}
