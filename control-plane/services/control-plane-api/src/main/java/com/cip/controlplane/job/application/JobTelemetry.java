package com.cip.controlplane.job.application;

import java.time.Duration;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Tracer;

/**
 * Traces and metrics of jobs (plan 002 section 9, D14). Labels are the job type and result only: never a tenant name,
 * slug or schema. Prometheus names: cp_jobs_total, cp_job_attempts, cp_job_duration_seconds.
 */
@Component
public class JobTelemetry {

    private final MeterRegistry meters;
    private final Tracer tracer;

    public JobTelemetry(MeterRegistry meters, Tracer tracer) {
        this.meters = meters;
        this.tracer = tracer;
    }

    public Tracer tracer() {
        return tracer;
    }

    /** Records one finished run of a job: result, attempts made in this run, and its duration. */
    public void finished(String type, String result, int attempts, Duration duration) {
        Counter.builder("cp.jobs").description("Finished job runs").tag("type", type).tag("result", result)
                .register(meters).increment();
        DistributionSummary.builder("cp.job.attempts").description("Step attempts in one job run").tag("type", type)
                .register(meters).record(attempts);
        Timer.builder("cp.job.duration").description("Duration of one job run (AC-002-1)").tag("type", type)
                .publishPercentileHistogram().register(meters).record(duration);
    }
}
