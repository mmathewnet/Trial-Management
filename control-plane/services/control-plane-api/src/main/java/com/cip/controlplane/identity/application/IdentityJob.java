package com.cip.controlplane.identity.application;

import java.util.List;

import org.springframework.stereotype.Component;

import com.cip.controlplane.job.application.JobContext;
import com.cip.controlplane.job.application.JobDefinition;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.job.application.StepResult;
import com.cip.controlplane.tenant.application.DirectoryEntry;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Repair of a tenant's identity (plan 003 D6): the realm brought back to the template with its first admin, and the
 * invite resent if it was never used. For tenants provisioned before spec 003 and for realms changed or deleted.
 */
@Component
public class IdentityJob implements JobDefinition {

    private final TenantIdentityService identity;
    private final TenantService tenants;

    public IdentityJob(TenantIdentityService identity, TenantService tenants) {
        this.identity = identity;
        this.tenants = tenants;
    }

    @Override
    public String type() {
        return JobType.IDENTITY.name();
    }

    @Override
    public List<StepHandler> steps() {
        return List.of(step("identity", ctx -> {
            identity.ensureIdentity(ctx.tenantId());
            return StepResult.done();
        }), step("invite", ctx -> identity.resendInviteIfUnused(ctx.tenantId())
                ? StepResult.done() : StepResult.skipped("first admin already set a password")));
    }

    @Override
    public List<String> redactions(JobContext context) {
        DirectoryEntry t = tenants.directoryEntry(context.tenantId());
        return List.of(t.realmName());
    }

    private static StepHandler step(String name, java.util.function.Function<JobContext, StepResult> body) {
        return new StepHandler() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public StepResult run(JobContext context) {
                return body.apply(context);
            }
        };
    }
}
