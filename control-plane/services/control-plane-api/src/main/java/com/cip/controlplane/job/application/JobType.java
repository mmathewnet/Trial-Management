package com.cip.controlplane.job.application;

/** Job types of the control plane. */
public enum JobType {
    /** Provision a new tenant (spec 002, FR-002-1). */
    PROVISION,
    /** Migrate one tenant schema as part of a wave (spec 002, FR-002-6). */
    MIGRATE,
    /** Create or repair a tenant's Keycloak realm and first admin (spec 003, plan D6). */
    IDENTITY
}
