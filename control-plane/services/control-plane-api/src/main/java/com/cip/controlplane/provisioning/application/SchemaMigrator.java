package com.cip.controlplane.provisioning.application;

/**
 * Applies the Liquibase tenant track to one tenant schema (FR-002-5, plan 002 D4, D9). Used by the provisioning
 * steps and by the migration runner.
 */
public interface SchemaMigrator {

    /** The highest tenant version available (FR-002-9). */
    int latestVersion();

    /** Whether the tenant changelog contains this version. */
    boolean hasVersion(int version);

    /** Brings the schema to {@code version}, without reference data (context {@code reference} excluded). */
    void migrate(String schemaName, int version);

    /** Applies the reference-data changesets (context {@code reference}) up to {@code version}. */
    void loadReferenceData(String schemaName, int version);
}
