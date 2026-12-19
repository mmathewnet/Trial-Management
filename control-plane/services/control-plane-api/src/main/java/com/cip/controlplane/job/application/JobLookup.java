package com.cip.controlplane.job.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.shared.error.ResourceNotFoundException;

/** Read access to jobs for other modules (plan section 9: the tenant detail shows its current job). */
@Service
public class JobLookup {

    private final JobRepository repository;

    public JobLookup(JobRepository repository) {
        this.repository = repository;
    }

    /** One job with its steps (FR-008-6); unknown id → 404. */
    @Transactional(readOnly = true)
    public JobDetails details(UUID id) {
        Job job = repository.findById(id).orElseThrow(ResourceNotFoundException::new);
        List<JobDetails.Step> steps = repository.findSteps(id).stream()
                .map(s -> new JobDetails.Step(s.name(), s.position(), s.status().name(), s.attempts(), s.error(),
                        s.startedAt(), s.finishedAt()))
                .toList();
        return new JobDetails(job.id(), job.type(), job.tenantId(), job.status().name(), job.attempts(), job.createdAt(),
                job.startedAt(), job.finishedAt(), job.lastError(), job.traceId(), steps);
    }

    /** The tenant's most recent job, if it has any. */
    @Transactional(readOnly = true)
    public Optional<JobSummary> currentJob(UUID tenantId) {
        return repository.findLatestForTenant(tenantId)
                .map(job -> new JobSummary(job.id(), job.type(), job.status().name()));
    }
}
