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
    private final Random random = new Random();

    public JobRunner(JobRepository repository, JobDefinitions definitions, JobsProperties properties, Clock clock) {
        this.repository = repository;
        this.definitions = definitions;
        this.retryPolicy = new RetryPolicy(properties.backoff(), properties.jitter());
        this.clock = clock;
    }

    /** Runs the job to its end: {@code SUCCEEDED}, or {@code FAILED} after a step used all its attempts. */
    public void run(Job job) {
        MDC.put("job_id", job.id().toString());
        MDC.put("tenant_id", job.tenantId().toString());
        try {
            Optional<JobDefinition> definition = definitions.find(job.type());
            if (definition.isEmpty()) {
                LOG.error("Job {} has unknown type {}", job.id(), job.type());
                repository.finishJob(job.id(), JobStatus.FAILED, "No definition for job type " + job.type(), clock.instant());
                return;
            }
            runSteps(job, definition.get());
        } finally {
            MDC.remove("job_id");
            MDC.remove("tenant_id");
        }
    }

    private void runSteps(Job job, JobDefinition definition) {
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
                return;
            }
            if (!runStep(job, definition, handler, redactions)) {
                return;
            }
        }
        repository.finishJob(job.id(), JobStatus.SUCCEEDED, null, clock.instant());
        LOG.info("Job {} ({}) succeeded", job.id(), job.type());
    }

    /** Runs one step with retries; returns false if the job failed. */
    private boolean runStep(Job job, JobDefinition definition, StepHandler handler, List<String> redactions) {
        for (int attempt = 1; attempt <= retryPolicy.maxAttempts(); attempt++) {
            if (attempt > 1) {
                sleep(retryPolicy.delayBefore(attempt, random));
            }
            JobContext context = new JobContext(job.id(), job.type(), job.tenantId(), job.payload(), attempt);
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

    private void fail(Job job, JobDefinition definition, JobContext context, String step, String error) {
        repository.finishJob(job.id(), JobStatus.FAILED, step + ": " + error, clock.instant());
        LOG.error("Job {} ({}) failed at step {}", job.id(), job.type(), step);
        try {
            definition.onFailed(context, error);
        } catch (RuntimeException e) {
            LOG.error("Failure handling of job {} failed: {}", job.id(), ErrorRedactor.summary(e, List.of()));
        }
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
