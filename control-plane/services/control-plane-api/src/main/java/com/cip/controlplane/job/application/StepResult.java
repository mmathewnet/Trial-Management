package com.cip.controlplane.job.application;

/** Outcome of a step that did not throw: done, or skipped with a reason (plan 002 D1). */
public record StepResult(boolean skipped, String reason) {

    private static final StepResult DONE = new StepResult(false, null);

    public static StepResult done() {
        return DONE;
    }

    public static StepResult skipped(String reason) {
        return new StepResult(true, reason);
    }
}
