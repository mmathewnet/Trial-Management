package com.cip.controlplane.job.domain;

/** Store of background jobs. Spec 002 adds claiming and completing jobs. */
public interface JobRepository {

    void add(Job job);
}
