package com.cip.controlplane.support;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.cip.controlplane.job.application.JobContext;
import com.cip.controlplane.job.application.JobDefinition;
import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.job.application.StepResult;

/**
 * Test-only fault injection (test spec 002 section 2): wraps a real job definition so chosen steps fail every attempt
 * before reaching the real step. Remove the fault and the real step runs again.
 */
public class FaultInjector {

    private final Set<String> failing = ConcurrentHashMap.newKeySet();

    public void failForever(String step) {
        failing.add(step);
    }

    public void clear() {
        failing.clear();
    }

    /** The definition with every step guarded by this injector. */
    public JobDefinition wrap(JobDefinition real) {
        return new JobDefinition() {
            @Override
            public String type() {
                return real.type();
            }

            @Override
            public List<StepHandler> steps() {
                return real.steps().stream().map(this::guard).toList();
            }

            @Override
            public void onFailed(JobContext context, String error) {
                real.onFailed(context, error);
            }

            @Override
            public void onRetry(JobContext context) {
                real.onRetry(context);
            }

            @Override
            public List<String> redactions(JobContext context) {
                return real.redactions(context);
            }

            private StepHandler guard(StepHandler step) {
                return new StepHandler() {
                    @Override
                    public String name() {
                        return step.name();
                    }

                    @Override
                    public StepResult run(JobContext context) {
                        if (failing.contains(step.name())) {
                            throw new IllegalStateException("Injected fault at step " + step.name());
                        }
                        return step.run(context);
                    }
                };
            }
        };
    }
}
