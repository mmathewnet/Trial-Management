package com.cip.controlplane.migration.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Body of {@code POST /migrations/waves} (plan 002 section 7, D11). Defaults: batches of 50, 5 in parallel. */
public record StartWaveRequest(
        @NotNull @Min(1) Integer targetVersion,
        @Min(1) @Max(500) Integer batchSize,
        @Min(1) @Max(5) Integer parallelism) {
}
