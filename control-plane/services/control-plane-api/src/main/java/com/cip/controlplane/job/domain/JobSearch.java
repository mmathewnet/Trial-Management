package com.cip.controlplane.job.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Filters and keyset position for listing jobs; {@code null} means "any" / "from the newest".
 *
 * @param limit rows to return (the caller asks for one more than a page to know whether there is a next page)
 */
public record JobSearch(UUID tenantId, String type, JobStatus status, Instant beforeCreatedAt, UUID beforeId, int limit) {
}
