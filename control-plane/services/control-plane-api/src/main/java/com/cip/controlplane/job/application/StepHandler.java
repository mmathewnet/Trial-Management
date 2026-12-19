package com.cip.controlplane.job.application;

/**
 * One step of a job (constitution 3.1, 3.2). Must be idempotent: running it again after a success, or after a
 * failure part-way through, must give the same end state (AC-002-3). Throwing means "failed, retry".
 */
public interface StepHandler {

    /** Stable name, stored with the job (at most 40 characters). */
    String name();

    StepResult run(JobContext context);
}
