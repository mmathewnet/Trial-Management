package com.cip.controlplane.job.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

/** All registered job types, by name. */
@Component
public class JobDefinitions {

    private final Map<String, JobDefinition> byType = new HashMap<>();

    public JobDefinitions(List<JobDefinition> definitions) {
        for (JobDefinition definition : definitions) {
            if (byType.put(definition.type(), definition) != null) {
                throw new IllegalStateException("Two job definitions for type " + definition.type());
            }
        }
    }

    public Optional<JobDefinition> find(String type) {
        return Optional.ofNullable(byType.get(type));
    }
}
