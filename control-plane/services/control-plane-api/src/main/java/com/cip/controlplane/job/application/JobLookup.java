package com.cip.controlplane.job.application;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.job.domain.JobRepository;

/** Read access to jobs for other modules (plan section 9: the tenant detail shows its current job). */
@Service
public class JobLookup {

    private final JobRepository repository;

    public JobLookup(JobRepository repository) {
        this.repository = repository;
    }

    /** The tenant's most recent job, if it has any. */
    @Transactional(readOnly = true)
    public Optional<JobSummary> currentJob(UUID tenantId) {
        return repository.findLatestForTenant(tenantId)
                .map(job -> new JobSummary(job.id(), job.type(), job.status().name()));
    }
}
