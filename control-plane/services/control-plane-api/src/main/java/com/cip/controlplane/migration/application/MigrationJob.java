package com.cip.controlplane.migration.application;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.cip.controlplane.job.application.JobContext;
import com.cip.controlplane.job.application.JobDefinition;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.job.application.StepResult;
import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.provisioning.application.TenantDdl;
import com.cip.controlplane.provisioning.application.TenantSchemaVersions;
import com.cip.controlplane.tenant.application.DirectoryEntry;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Migrates one tenant schema to a wave's target version (FR-002-6, FR-002-7). Payload: {@code waveId},
 * {@code targetVersion}. A tenant that fails for good is flagged {@code MIGRATION_FAILED} and stays usable on its
 * old version (plan 002 D10); the wave goes on.
 */
@Component
public class MigrationJob implements JobDefinition {

    private final TenantService tenants;
    private final SchemaMigrator migrator;
    private final TenantDdl ddl;
    private final TenantSchemaVersions versions;
    private final WaveRepository waves;

    public MigrationJob(TenantService tenants, SchemaMigrator migrator, TenantDdl ddl, TenantSchemaVersions versions,
            WaveRepository waves) {
        this.tenants = tenants;
        this.migrator = migrator;
        this.ddl = ddl;
        this.versions = versions;
        this.waves = waves;
    }

    @Override
    public String type() {
        return JobType.MIGRATE.name();
    }

    @Override
    public List<StepHandler> steps() {
        return List.of(new StepHandler() {
            @Override
            public String name() {
                return "migrate";
            }

            @Override
            public StepResult run(JobContext context) {
                DirectoryEntry t = tenants.directoryEntry(context.tenantId());
                int target = targetVersion(context);
                UUID wave = waveId(context);
                versions.markMigrating(t.tenantId(), wave);
                migrator.migrate(t.schemaName(), target);
                ddl.protectChangelog(t.schemaName(), t.dbRole());
                versions.recordCurrent(t.tenantId(), target, wave);
                waves.setItemResult(wave, t.tenantId(), "SUCCEEDED");
                return StepResult.done();
            }
        });
    }

    @Override
    public void onFailed(JobContext context, String error) {
        versions.markFailed(context.tenantId(), error);
        waves.setItemResult(waveId(context), context.tenantId(), "FAILED");
    }

    /** An operator retries a failed tenant: it counts as running again in its wave. */
    @Override
    public void onRetry(JobContext context) {
        waves.setItemResult(waveId(context), context.tenantId(), "RUNNING");
    }

    @Override
    public List<String> redactions(JobContext context) {
        DirectoryEntry t = tenants.directoryEntry(context.tenantId());
        return List.of(t.schemaName(), t.dbRole());
    }

    private static int targetVersion(JobContext context) {
        return ((Number) context.payload().get("targetVersion")).intValue();
    }

    private static UUID waveId(JobContext context) {
        return UUID.fromString((String) context.payload().get("waveId"));
    }
}
