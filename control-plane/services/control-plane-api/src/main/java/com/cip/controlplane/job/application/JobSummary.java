package com.cip.controlplane.job.application;

import java.util.UUID;

/** What other modules may know about a job: id, type and status. */
public record JobSummary(UUID id, String type, String status) {
}
