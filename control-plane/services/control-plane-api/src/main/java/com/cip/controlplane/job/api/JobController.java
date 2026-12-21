package com.cip.controlplane.job.api;

import java.util.UUID;

import org.springframework.http.ResponseEntity;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.job.application.JobAdministration;
import com.cip.controlplane.job.application.JobDetails;
import com.cip.controlplane.job.application.JobListItem;
import com.cip.controlplane.job.application.JobPage;
import com.cip.controlplane.job.application.JobLookup;
import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;

/** Platform API for jobs (spec 002, plan 002 section 7). HTTP only. */
@RestController
public class JobController {

    private final JobLookup lookup;
    private final JobAdministration administration;

    public JobController(JobLookup lookup, JobAdministration administration) {
        this.lookup = lookup;
        this.administration = administration;
    }

    /** Newest first, filters and cursor paging (spec 010 D7). */
    @GetMapping("/api/v1/jobs")
    @RequiresPermission(Permission.JOB_READ)
    public JobListResponse list(
            @RequestParam(name = "tenantId", required = false) String tenantId,
            @RequestParam(name = "type", required = false) String type,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "page[size]", required = false) String pageSize,
            @RequestParam(name = "page[after]", required = false) String after) {
        JobPage page = lookup.list(tenantId, type, status, pageSize, after);
        return new JobListResponse(page.items(), new JobListResponse.Page(page.next()));
    }

    /** A page of jobs and the cursor of the next page ({@code null} on the last). */
    public record JobListResponse(java.util.List<JobListItem> items, Page page) {
        public record Page(String next) {
        }
    }

    @GetMapping("/api/v1/jobs/{id}")
    @RequiresPermission(Permission.JOB_READ)
    public JobDetails get(@PathVariable UUID id) {
        return lookup.details(id);
    }

    /** Retry a failed job from its failed step. */
    @PostMapping("/api/v1/jobs/{id}:retry")
    @ApiResponse(responseCode = "202", description = "Job queued again from its failed step")
    @RequiresPermission(Permission.JOB_RETRY)
    public ResponseEntity<JobDetails> retry(@PathVariable UUID id) {
        return ResponseEntity.accepted().body(administration.retry(id));
    }
}
