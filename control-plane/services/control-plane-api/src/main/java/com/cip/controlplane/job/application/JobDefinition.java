package com.cip.controlplane.job.application;

import java.util.List;

/** A job type: its ordered steps and what happens when it fails for good. Registered as a Spring bean. */
public interface JobDefinition {

    /** The job type name stored in {@code control.jobs.type}. */
    String type();

    List<StepHandler> steps();

    /** Called once after the job failed for good, with the redacted error (for example: mark the tenant FAILED). */
    default void onFailed(JobContext context, String error) {
    }

    /**
     * Called when an operator retries a failed job, in the same transaction as the requeue (for example: tenant
     * {@code FAILED → PROVISIONING}). Throwing cancels the retry.
     */
    default void onRetry(JobContext context) {
    }

    /** Names to hide in stored and logged errors, such as the tenant's schema and role (plan 002 D13). */
    default List<String> redactions(JobContext context) {
        return List.of();
    }
}
