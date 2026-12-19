package com.cip.controlplane.job.application;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Job worker settings (FR-002-3, FR-002-4, plan 002 D7, D8).
 *
 * @param workerEnabled run the worker in this instance (off in tests unless a test needs it)
 * @param pollInterval  how often the worker looks for jobs
 * @param parallelism   jobs run at once by one instance (D11: 5)
 * @param lease         how long a claimed job is held without a heartbeat
 * @param heartbeat     how often running jobs' leases are renewed
 * @param backoff       delay before each retry of a failing step
 * @param jitter        variation of each delay, for example 0.2 = ±20 %
 */
@ConfigurationProperties("cp.jobs")
public record JobsProperties(
        @DefaultValue("true") boolean workerEnabled,
        @DefaultValue("1s") Duration pollInterval,
        @DefaultValue("5") int parallelism,
        @DefaultValue("60s") Duration lease,
        @DefaultValue("15s") Duration heartbeat,
        @DefaultValue({"2s", "8s", "30s"}) List<Duration> backoff,
        @DefaultValue("0.2") double jitter) {
}
