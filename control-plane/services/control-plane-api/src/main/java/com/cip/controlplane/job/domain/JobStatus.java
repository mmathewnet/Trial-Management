package com.cip.controlplane.job.domain;

/** Job states; the CHECK constraint on {@code control.jobs.status} allows exactly these. */
public enum JobStatus {
    QUEUED, RUNNING, SUCCEEDED, FAILED
}
