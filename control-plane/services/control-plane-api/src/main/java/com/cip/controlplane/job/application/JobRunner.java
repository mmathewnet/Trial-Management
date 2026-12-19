package com.cip.controlplane.job.application;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.job.domain.JobStatus;
import com.cip.controlplane.job.domain.JobStep;
import com.cip.controlplane.job.domain.RetryPolicy;
import com.cip.controlplane.job.domain.StepStatus;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;

/**
 * Runs one claimed job (FR-002-2, FR-002-3, plan 002 D8): its steps in order from the first one not finished,
 * each retried with backoff, and records every attempt. A job resumed after a crash or a retry skips the steps
 * already finished (constitution 3.2).
 */
@Component
public class JobRunner {

    private static final Logger LOG = LoggerFactory.getLogger(JobRunner.class);

    private final JobRepository repository;
    private final JobDefinitions definitions;
    private final RetryPolicy retryPolicy;
    private final Clock clock;
    private final JobTelemetry telemetry;
    private final Random random = new Random();

    public JobRunner(JobRepository repository, JobDefinitions definitions, JobsProperties properties, Clock clock,
            JobTelemetry telemetry) {
        this.repository = repository;
        this.definitions = definitions;
        this.retryPolicy = new RetryPolicy(properties.backoff(), properties.jitter());
        this.clock = clock;
        this.telemetry = telemetry;
    }

    /** Runs the job to its end: {@code SUCCEEDED}, or {@code FAILED} after a step used all its attempts. */
    @SuppressWarnings("try") // the scope only puts the span in context
    public void run(Job job) {
        MDC.put("job_id", job.id().toString());
        MDC.put("tenant_id", job.tenantId().toString());
        Tracer tracer = telemetry.tracer();
        Span span = tracer.nextSpan().name("job " + job.type())
                .tag("job_id", job.id().toString()).tag("job_type", job.type()).tag("tenant_id", job.tenantId().toString())
                .start();
        long started = System.nanoTime();
        int[] attempts = {0};
        String result = "FAILED";
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            repository.setTraceId(job.id(), span.context().traceId());
            Optional<JobDefinition> definition = definitions.find(job.type());
            if (definition.isEmpty()) {
                LOG.error("Job {} has unknown type {}", job.id(), job.type());
                repository.finishJob(job.id(), JobStatus.FAILED, "No definition for job type " + job.type(), clock.instant());
                return;
            }
            result = runSteps(job, definition.get(), attempts) ? "SUCCEEDED" : "FAILED";
        } finally {
            span.tag("result", result).end();
            telemetry.finished(job.type(), result, attempts[0], java.time.Duration.ofNanos(System.nanoTime() - started));
            MDC.remove("job_id");
            MDC.remove("tenant_id");
        }
    }

    private boolean runSteps(Job job, JobDefinition definition, int[] attempts) {
        Map<String, StepHandler> handlers = definition.steps().stream()
                .collect(Collectors.toMap(StepHandler::name, Function.identity()));
        Map<String, JobStep> recorded = repository.findSteps(job.id()).stream()
                .collect(Collectors.toMap(JobStep::name, Function.identity()));
        JobContext baseContext = new JobContext(job.id(), job.type(), job.tenantId(), job.payload(), 1);
        List<String> redactions = definition.redactions(baseContext);

        for (String stepName : job.steps()) {
            JobStep step = recorded.get(stepName);
            if (step != null && step.status().isFinished()) {
                continue;
            }
            StepHandler handler = handlers.get(stepName);
            if (handler == null) {
                fail(job, definition, baseContext, stepName, "No handler for step " + stepName);
                return false;
            }
            if (!runStepTraced(job, definition, handler, redactions, attempts)) {
                return false;
            }
        }
        repository.finishJob(job.id(), JobStatus.SUCCEEDED, null, clock.instant());
        LOG.info("Job {} ({}) succeeded", job.id(), job.type());
        return true;
    }

    /** One span per step, covering its retries (plan 002 section 9). */
    @SuppressWarnings("try")
    private boolean runStepTraced(Job job, JobDefinition definition, StepHandler handler, List<String> redactions,
            int[] attempts) {
        Tracer tracer = telemetry.tracer();
        Span span = tracer.nextSpan().name("job step " + handler.name())
                .tag("job_id", job.id().toString()).tag("step", handler.name()).tag("tenant_id", job.tenantId().toString())
                .start();
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            return runStep(job, definition, handler, redactions, attempts);
        } finally {
            span.end();
        }
    }

    /** Runs one step with retries; returns false if the job failed. */
    private boolean runStep(Job job, JobDefinition definition, StepHandler handler, List<String> redactions,
            int[] attempts) {
        for (int attempt = 1; attempt <= retryPolicy.maxAttempts(); attempt++) {
            if (attempt > 1) {
                sleep(retryPolicy.delayBefore(attempt, random));
            }
            JobContext context = new JobContext(job.id(), job.type(), job.tenantId(), job.payload(), attempt);
            attempts[0]++;
            repository.startStep(job.id(), handler.name(), clock.instant());
            LOG.info("Job {} step {} attempt {} started", job.id(), handler.name(), attempt);
            try {
                StepResult result = handler.run(context);
                repository.finishStep(job.id(), handler.name(), result.skipped() ? StepStatus.SKIPPED : StepStatus.SUCCEEDED,
                        result.reason(), clock.instant());
                LOG.info("Job {} step {} {}", job.id(), handler.name(), result.skipped() ? "skipped" : "succeeded");
                return true;
            } catch (RuntimeException e) {
                String summary = ErrorRedactor.summary(e, redactions);
                boolean last = attempt == retryPolicy.maxAttempts();
                repository.finishStep(job.id(), handler.name(), last ? StepStatus.FAILED : StepStatus.RUNNING, summary,
                        clock.instant());
                LOG.warn("Job {} step {} attempt {} failed: {}", job.id(), handler.name(), attempt, summary);
                if (last) {
                    LOG.error("Job {} step {} failed for good\n{}", job.id(), handler.name(),
                            ErrorRedactor.fullTrace(e, redactions));
                    fail(job, definition, context, handler.name(), summary);
                    return false;
                }
            }
        }
        return false;
    }

    /**
     * Failure handling first (for example tenant FAILED), then the job FAILED: whoever sees a failed job also sees its
     * consequences.
     */
    private void fail(Job job, JobDefinition definition, JobContext context, String step, String error) {
        try {
            definition.onFailed(context, error);
        } catch (RuntimeException e) {
            LOG.error("Failure handling of job {} failed: {}", job.id(), ErrorRedactor.summary(e, List.of()));
        }
        repository.finishJob(job.id(), JobStatus.FAILED, step + ": " + error, clock.instant());
        LOG.error("Job {} ({}) failed at step {}", job.id(), job.type(), step);
    }

    private static void sleep(Duration delay) {
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to retry", e);
        }
    }
}
