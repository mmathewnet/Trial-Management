package com.cip.controlplane.job.application;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.job.domain.JobSearch;
import com.cip.controlplane.job.domain.JobStatus;
import com.cip.controlplane.shared.error.FieldError;
import com.cip.controlplane.shared.error.ResourceNotFoundException;
import com.cip.controlplane.shared.error.ValidationException;
import com.cip.controlplane.shared.paging.PageCursor;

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

    static final int DEFAULT_PAGE_SIZE = 25;
    static final int MAX_PAGE_SIZE = 100;

    /**
     * Jobs newest first, filtered by tenant, type and status, with cursor paging (spec 010 D7, FR-010-8). Invalid
     * filters or cursor → 400 with every field error.
     */
    @Transactional(readOnly = true)
    public JobPage list(String tenantId, String type, String status, String pageSize, String after) {
        List<FieldError> errors = new ArrayList<>();
        UUID tenant = null;
        if (tenantId != null) {
            try {
                tenant = UUID.fromString(tenantId);
            } catch (IllegalArgumentException e) {
                errors.add(new FieldError("tenantId", "must be a tenant id"));
            }
        }
        if (type != null && Arrays.stream(JobType.values()).noneMatch(t -> t.name().equals(type))) {
            errors.add(new FieldError("type", "must be one of " + Arrays.toString(JobType.values())));
        }
        JobStatus statusFilter = null;
        if (status != null) {
            try {
                statusFilter = JobStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                errors.add(new FieldError("status", "must be one of " + Arrays.toString(JobStatus.values())));
            }
        }
        int size = DEFAULT_PAGE_SIZE;
        if (pageSize != null) {
            try {
                size = Integer.parseInt(pageSize);
            } catch (NumberFormatException e) {
                size = -1;
            }
            if (size < 1 || size > MAX_PAGE_SIZE) {
                errors.add(new FieldError("page[size]", "must be a number from 1 to " + MAX_PAGE_SIZE));
            }
        }
        PageCursor cursor = null;
        if (after != null) {
            cursor = PageCursor.decode(after).orElse(null);
            if (cursor == null) {
                errors.add(new FieldError("page[after]", "is not a valid cursor"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        List<Job> rows = repository.search(new JobSearch(tenant, type, statusFilter,
                cursor == null ? null : cursor.createdAt(), cursor == null ? null : cursor.id(), size + 1));
        boolean more = rows.size() > size;
        List<Job> page = more ? rows.subList(0, size) : rows;
        String next = more ? new PageCursor(page.get(page.size() - 1).createdAt(), page.get(page.size() - 1).id()).encode() : null;
        return new JobPage(page.stream().map(j -> new JobListItem(j.id(), j.type(), j.tenantId(), j.status().name(),
                j.attempts(), j.createdAt(), j.startedAt(), j.finishedAt(), j.lastError())).toList(), next);
    }

    /** The tenant's most recent job, if it has any. */
    @Transactional(readOnly = true)
    public Optional<JobSummary> currentJob(UUID tenantId) {
        return repository.findLatestForTenant(tenantId)
                .map(job -> new JobSummary(job.id(), job.type(), job.status().name()));
    }
}
