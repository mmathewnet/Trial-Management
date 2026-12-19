package com.cip.controlplane.job.application;

/** Types of background job. Spec 002 adds {@code MIGRATE} and the worker that runs them. */
public enum JobType {
    /** Provision a new tenant (spec 002). */
    PROVISION
}
