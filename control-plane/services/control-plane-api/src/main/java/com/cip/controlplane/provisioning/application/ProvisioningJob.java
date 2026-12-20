package com.cip.controlplane.provisioning.application;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.cip.controlplane.identity.application.TenantIdentityService;
import com.cip.controlplane.job.application.JobContext;
import com.cip.controlplane.job.application.JobDefinition;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.job.application.StepResult;
import com.cip.controlplane.provisioning.domain.SchemaIdentifiers;
import com.cip.controlplane.tenant.application.DirectoryEntry;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * The provisioning job (FR-002-1, plan 002 section 6): turns a {@code REQUESTED} tenant into an {@code ACTIVE} one
 * with its own schema, role, grants, the latest tenant version, its Keycloak realm and an invited first admin
 * (spec 003). Step 7 is v2 (plan 002 D2). Every step is idempotent (AC-002-3). The tenant's status changes only through
 * {@code tenant.application}, which locks the tenant and writes history and audit.
 */
@Component
public class ProvisioningJob implements JobDefinition {

    private static final Logger LOG = LoggerFactory.getLogger(ProvisioningJob.class);
    private static final Set<String> PROVISIONABLE = Set.of("REQUESTED", "PROVISIONING", "FAILED");

    private final TenantService tenants;
    private final TenantDdl ddl;
    private final SchemaMigrator migrator;
    private final TenantSchemaVersions versions;
    private final TenantIdentityService identity;

    public ProvisioningJob(TenantService tenants, TenantDdl ddl, SchemaMigrator migrator, TenantSchemaVersions versions,
            TenantIdentityService identity) {
        this.tenants = tenants;
        this.ddl = ddl;
        this.migrator = migrator;
        this.versions = versions;
        this.identity = identity;
    }

    @Override
    public String type() {
        return JobType.PROVISION.name();
    }

    @Override
    public List<StepHandler> steps() {
        return List.of(
                step("validate", this::validate),
                step("create-schema", ctx -> {
                    ddl.createSchema(target(ctx).schemaName());
                    return StepResult.done();
                }),
                step("create-role", ctx -> {
                    DirectoryEntry t = target(ctx);
                    ddl.createRoleAndGrants(t.schemaName(), t.dbRole());
                    return StepResult.done();
                }),
                step("migrate-schema", this::migrateSchema),
                step("reference-data", ctx -> {
                    DirectoryEntry t = target(ctx);
                    migrator.loadReferenceData(t.schemaName(), currentVersion(t.tenantId()));
                    ddl.protectChangelog(t.schemaName(), t.dbRole());
                    return StepResult.done();
                }),
                step("identity", ctx -> {
                    identity.ensureIdentity(ctx.tenantId());
                    return StepResult.done();
                }),
                step("activate", this::activate));
    }

    @Override
    public void onFailed(JobContext context, String error) {
        String status = tenants.directoryEntry(context.tenantId()).status();
        if ("PROVISIONING".equals(status)) {
            tenants.markFailed(context.tenantId(), truncate("Provisioning failed: " + error));
        }
    }

    /** A retried job resumes after {@code validate}, so the tenant goes {@code FAILED → PROVISIONING} here (D8). */
    @Override
    public void onRetry(JobContext context) {
        if ("FAILED".equals(tenants.directoryEntry(context.tenantId()).status())) {
            tenants.markProvisioning(context.tenantId());
        }
    }

    @Override
    public List<String> redactions(JobContext context) {
        DirectoryEntry t = tenants.directoryEntry(context.tenantId());
        return List.of(t.schemaName(), t.dbRole(), t.realmName());
    }

    /** Step 1: the tenant may be provisioned, its names are valid, and it is {@code PROVISIONING}. */
    private StepResult validate(JobContext ctx) {
        DirectoryEntry t = target(ctx);
        if (!PROVISIONABLE.contains(t.status())) {
            throw new IllegalStateException("Tenant in status " + t.status() + " cannot be provisioned");
        }
        if (!"PROVISIONING".equals(t.status())) {
            tenants.markProvisioning(t.tenantId());
        }
        checkNames(t);
        return StepResult.done();
    }

    /** Step 4: latest tenant version (FR-002-9); Liquibase tables kept from the tenant role. */
    private StepResult migrateSchema(JobContext ctx) {
        DirectoryEntry t = target(ctx);
        int latest = migrator.latestVersion();
        migrator.migrate(t.schemaName(), latest);
        ddl.protectChangelog(t.schemaName(), t.dbRole());
        versions.recordCurrent(t.tenantId(), latest, null);
        return StepResult.done();
    }

    /** Step 8: {@code ACTIVE} (already active on a resumed job), then the first admin's invite, once (spec 003 D5). */
    private StepResult activate(JobContext ctx) {
        DirectoryEntry t = target(ctx);
        if (!"ACTIVE".equals(t.status())) {
            tenants.markActive(t.tenantId());
        }
        identity.sendInviteOnce(t.tenantId());
        LOG.info("Tenant {} provisioned", t.tenantId());
        return StepResult.done();
    }

    /** Schema and role names re-validated before any DDL (constitution 1.4, TS-002-34). */
    static void checkNames(DirectoryEntry t) {
        SchemaIdentifiers.require(t.schemaName());
        SchemaIdentifiers.require(t.dbRole());
        if (!t.dbRole().equals(t.schemaName() + "_rw")) {
            throw new IllegalArgumentException("Tenant role does not match its schema");
        }
    }

    private int currentVersion(UUID tenantId) {
        return versions.find(tenantId).map(TenantSchemaVersions.SchemaVersion::version)
                .orElseThrow(() -> new IllegalStateException("Tenant schema version not recorded"));
    }

    private DirectoryEntry target(JobContext ctx) {
        return tenants.directoryEntry(ctx.tenantId());
    }

    private static String truncate(String text) {
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    private static StepHandler step(String name, java.util.function.Function<JobContext, StepResult> body) {
        return new NamedStep(name, body);
    }

    /** A provisioning step: a name and its body. */
    record NamedStep(String name, java.util.function.Function<JobContext, StepResult> body) implements StepHandler {
        @Override
        public StepResult run(JobContext context) {
            return body.apply(context);
        }
    }
}
