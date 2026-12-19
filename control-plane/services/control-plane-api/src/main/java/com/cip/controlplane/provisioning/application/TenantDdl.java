package com.cip.controlplane.provisioning.application;

/** Tenant schema and role DDL run as {@code cp_provisioner} (FR-002-1 steps 2 and 3, plan 002 D6). Idempotent. */
public interface TenantDdl {

    /** Creates the schema if missing, owned by {@code cp_provisioner}; nothing for {@code PUBLIC}. */
    void createSchema(String schemaName);

    /**
     * Creates the tenant role if missing ({@code NOLOGIN}); grants it {@code USAGE} on its schema and DML on its tables
     * and sequences, now and by default for later tables; grants it to {@code dp_app} {@code WITH INHERIT FALSE,
     * SET TRUE} (ADR-009 §4.2).
     */
    void createRoleAndGrants(String schemaName, String roleName);

    /** Takes Liquibase's own tables out of the tenant role's reach (they get default privileges otherwise). */
    void protectChangelog(String schemaName, String roleName);
}
