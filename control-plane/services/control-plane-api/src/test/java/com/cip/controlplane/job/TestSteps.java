package com.cip.controlplane.job;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.cip.controlplane.job.application.JobContext;
import com.cip.controlplane.job.application.JobDefinition;
import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.job.application.StepResult;

/**
 * Test-only job type {@code TEST_JOB} with steps s1, s2, s3 whose behaviour each test sets: fail a number of times,
 * fail with a message, or be skipped. Records every call (test spec 002 section 2, fault injection).
 */
public class TestSteps implements JobDefinition {

    public static final String TYPE = "TEST_JOB";

    private final Map<String, AtomicInteger> failuresLeft = new ConcurrentHashMap<>();
    private final Map<String, String> failureMessage = new ConcurrentHashMap<>();
    private final Map<String, String> skipReason = new ConcurrentHashMap<>();
    private final Map<String, List<Instant>> calls = new ConcurrentHashMap<>();
    private final List<String> failedErrors = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile List<String> redactions = List.of();

    public void reset() {
        failuresLeft.clear();
        failureMessage.clear();
        skipReason.clear();
        calls.clear();
        failedErrors.clear();
        redactions = List.of();
    }

    public void failTimes(String step, int times, String message) {
        failuresLeft.put(step, new AtomicInteger(times));
        failureMessage.put(step, message);
    }

    public void skip(String step, String reason) {
        skipReason.put(step, reason);
    }

    public void redact(List<String> names) {
        redactions = List.copyOf(names);
    }

    public List<Instant> calls(String step) {
        return calls.getOrDefault(step, List.of());
    }

    public List<String> failedErrors() {
        return failedErrors;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public List<StepHandler> steps() {
        return List.of(handler("s1"), handler("s2"), handler("s3"));
    }

    @Override
    public void onFailed(JobContext context, String error) {
        failedErrors.add(error);
    }

    @Override
    public List<String> redactions(JobContext context) {
        return redactions;
    }

    private StepHandler handler(String name) {
        return new StepHandler() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public StepResult run(JobContext context) {
                calls.computeIfAbsent(name, k -> new ArrayList<>()).add(Instant.now());
                AtomicInteger left = failuresLeft.get(name);
                if (left != null && left.getAndDecrement() > 0) {
                    throw new IllegalStateException(failureMessage.get(name));
                }
                String reason = skipReason.get(name);
                return reason == null ? StepResult.done() : StepResult.skipped(reason);
            }
        };
    }
}
