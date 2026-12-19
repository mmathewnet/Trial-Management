package com.cip.controlplane.job.application;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.audit.application.AuditEntry;
import com.cip.controlplane.audit.application.AuditRecorder;
import com.cip.controlplane.audit.application.AuditResult;
import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.job.domain.JobStatus;
import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.error.ResourceNotFoundException;

/** Operator actions on jobs (plan 002 section 7). */
@Service
public class JobAdministration {

    private static final Logger LOG = LoggerFactory.getLogger(JobAdministration.class);

    private final JobRepository repository;
    private final JobDefinitions definitions;
    private final JobLookup lookup;
    private final AuditRecorder audit;
    private final Clock clock;

    public JobAdministration(JobRepository repository, JobDefinitions definitions, JobLookup lookup, AuditRecorder audit,
            Clock clock) {
        this.repository = repository;
        this.definitions = definitions;
        this.lookup = lookup;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Retries a {@code FAILED} job from its failed step (FR-002-2, plan 002 D8). The job row is locked, so two retries
     * at once cannot both succeed (AC-002-4); a tenant with another active job gets 409 {@code job-in-progress}.
     */
    @Transactional
    public JobDetails retry(UUID id) {
        Job job = repository.lockForRetry(id).orElseThrow(ResourceNotFoundException::new);
        if (job.status() != JobStatus.FAILED) {
            throw new ApiProblemException(ProblemType.INVALID_JOB_STATE, "Only a failed job can be retried.",
                    Map.of("currentStatus", job.status().name()));
        }
        try {
            repository.requeue(id, clock.instant());
        } catch (DuplicateKeyException e) {
            throw new ApiProblemException(ProblemType.JOB_IN_PROGRESS,
                    "Another job is queued or running for this tenant. Retry when it has finished.");
        }
        definitions.find(job.type()).ifPresent(d -> d.onRetry(
                new JobContext(job.id(), job.type(), job.tenantId(), job.payload(), 1)));
        audit.record(new AuditEntry("job.retry", "job/" + id, job.tenantId(), Map.of("status", "FAILED"),
                Map.of("status", "QUEUED"), AuditResult.SUCCESS));
        LOG.info("Job {} ({}) queued again for retry", id, job.type());
        return lookup.details(id);
    }
}
