package com.cip.controlplane.job.domain;

import java.util.Optional;
import java.util.UUID;

/** Store of background jobs. Spec 002 adds claiming and completing jobs. */
public interface JobRepository {

    void add(Job job);

    /** The tenant's most recently created job. */
    Optional<Job> findLatestForTenant(UUID tenantId);
}
