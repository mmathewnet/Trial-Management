package com.cip.controlplane.job;

import java.util.UUID;

import com.cip.controlplane.support.TestDb;

/** Minimal tenant rows for job tests (jobs reference a tenant). */
final class JobTestData {

    private JobTestData() {
    }

    static UUID insertTenant(String slug) {
        UUID id = UUID.randomUUID();
        String schema = "tenant_" + slug.replace('-', '_');
        TestDb.execute("INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, "
                + "schema_name, db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('" + id + "', '"
                + slug + "', 'Test', 'growth', 'x@example.test', 'REQUESTED', '" + schema + "', '" + schema + "_rw', 't-"
                + slug + "', '" + slug + "', now(), 'test', now())");
        return id;
    }
}
