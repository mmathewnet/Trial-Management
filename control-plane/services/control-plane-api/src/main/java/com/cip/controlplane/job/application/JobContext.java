package com.cip.controlplane.job.application;

import java.util.Map;
import java.util.UUID;

/** What a step knows about its job. {@code attempt} counts from 1 for the current step. */
public record JobContext(UUID jobId, String type, UUID tenantId, Map<String, Object> payload, int attempt) {
}
