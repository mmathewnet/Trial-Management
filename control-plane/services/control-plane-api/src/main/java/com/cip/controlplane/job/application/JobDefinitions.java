package com.cip.controlplane.job.application;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * All registered job types, by name. Collected on first use, not at start-up: job definitions use services (such as
 * the tenant service) that themselves enqueue jobs, and a lazy lookup keeps that from being a dependency cycle.
 */
@Component
public class JobDefinitions {

    private final ObjectProvider<JobDefinition> provider;
    private volatile Map<String, JobDefinition> byType;

    public JobDefinitions(ObjectProvider<JobDefinition> provider) {
        this.provider = provider;
    }

    public Optional<JobDefinition> find(String type) {
        return Optional.ofNullable(definitions().get(type));
    }

    private Map<String, JobDefinition> definitions() {
        Map<String, JobDefinition> map = byType;
        if (map == null) {
            Map<String, JobDefinition> built = new HashMap<>();
            provider.orderedStream().forEach(definition -> {
                if (built.put(definition.type(), definition) != null) {
                    throw new IllegalStateException("Two job definitions for type " + definition.type());
                }
            });
            byType = map = Map.copyOf(built);
        }
        return map;
    }
}
