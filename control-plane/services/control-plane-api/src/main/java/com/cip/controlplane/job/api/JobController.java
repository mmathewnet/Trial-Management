package com.cip.controlplane.job.api;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.job.application.JobAdministration;
import com.cip.controlplane.job.application.JobDetails;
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

    @GetMapping("/api/v1/jobs/{id}")
    @RequiresPermission(Permission.JOB_READ)
    public JobDetails get(@PathVariable UUID id) {
        return lookup.details(id);
    }

    /** Retry a failed job from its failed step. */
    @PostMapping("/api/v1/jobs/{id}:retry")
    @RequiresPermission(Permission.JOB_RETRY)
    public ResponseEntity<JobDetails> retry(@PathVariable UUID id) {
        return ResponseEntity.accepted().body(administration.retry(id));
    }
}
