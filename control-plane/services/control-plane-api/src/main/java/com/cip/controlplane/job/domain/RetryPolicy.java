package com.cip.controlplane.job.domain;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Retries of a failing step (FR-002-3, plan 002 D8): one retry per backoff entry, each delay varied by
 * {@code jitter} (for example 0.2 = ±20 %) so retries of many jobs do not line up.
 */
public record RetryPolicy(List<Duration> backoff, double jitter) {

    public RetryPolicy {
        backoff = List.copyOf(Objects.requireNonNull(backoff, "backoff"));
        if (jitter < 0 || jitter >= 1) {
            throw new IllegalArgumentException("jitter must be in [0, 1)");
        }
    }

    /** First attempt plus one retry per backoff entry. */
    public int maxAttempts() {
        return backoff.size() + 1;
    }

    /** Delay before attempt {@code attempt} (2 = first retry). */
    public Duration delayBefore(int attempt, RandomGenerator random) {
        if (attempt < 2 || attempt > maxAttempts()) {
            throw new IllegalArgumentException("No retry for attempt " + attempt);
        }
        long base = backoff.get(attempt - 2).toMillis();
        double factor = 1 + (random.nextDouble() * 2 - 1) * jitter;
        return Duration.ofMillis(Math.round(base * factor));
    }
}
