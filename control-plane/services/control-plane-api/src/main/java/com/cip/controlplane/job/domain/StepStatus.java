package com.cip.controlplane.job.domain;

/** Status of one job step (FR-002-2); the CHECK constraint on provisioning_job_steps allows exactly these. */
public enum StepStatus {
    PENDING, RUNNING, SUCCEEDED, FAILED, SKIPPED;

    /** Done for good: a resumed job does not run the step again. */
    public boolean isFinished() {
        return this == SUCCEEDED || this == SKIPPED;
    }
}
