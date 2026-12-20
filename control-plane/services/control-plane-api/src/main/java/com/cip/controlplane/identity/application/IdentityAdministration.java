package com.cip.controlplane.identity.application;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.audit.application.AuditEntry;
import com.cip.controlplane.audit.application.AuditRecorder;
import com.cip.controlplane.audit.application.AuditResult;
import com.cip.controlplane.job.application.JobDetails;
import com.cip.controlplane.job.application.JobLookup;
import com.cip.controlplane.job.application.JobQueue;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.tenant.application.TenantService;

/** Operator actions on a tenant's identity (plan 003 D6, D12). */
@Service
public class IdentityAdministration {

    private static final Set<String> REPAIRABLE = Set.of("ACTIVE", "SUSPENDED");

    private final TenantService tenants;
    private final JobQueue jobs;
    private final JobLookup jobLookup;
    private final AuditRecorder audit;

    public IdentityAdministration(TenantService tenants, JobQueue jobs, JobLookup jobLookup, AuditRecorder audit) {
        this.tenants = tenants;
        this.jobs = jobs;
        this.jobLookup = jobLookup;
        this.audit = audit;
    }

    /** Enqueues an {@code IDENTITY} job for an {@code ACTIVE} or {@code SUSPENDED} tenant. */
    @Transactional
    public JobDetails repair(UUID tenantId) {
        String status = tenants.directoryEntry(tenantId).status();
        if (!REPAIRABLE.contains(status)) {
            throw new ApiProblemException(ProblemType.INVALID_TRANSITION,
                    "Only an active or suspended tenant's identity can be repaired.", Map.of("currentStatus", status));
        }
        UUID jobId;
        try {
            jobId = jobs.enqueue(JobType.IDENTITY, tenantId, Map.of());
        } catch (DataIntegrityViolationException e) {
            throw new ApiProblemException(ProblemType.JOB_IN_PROGRESS,
                    "Another job is queued or running for this tenant. Retry when it has finished.");
        }
        audit.record(new AuditEntry("identity.repair", "tenant/" + tenantId + "/realm", tenantId, null,
                Map.of("jobId", jobId.toString()), AuditResult.SUCCESS));
        return jobLookup.details(jobId);
    }
}
