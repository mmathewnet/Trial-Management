package com.cip.controlplane.migration.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Schema version of every provisioned tenant (FR-002-6 user story "which tenants are behind"). No schema names. */
public record MigrationStatus(int latestVersion, Map<Integer, Long> counts, List<Item> items, Page page) {

    public record Item(UUID tenantId, String slug, int version, String status, Instant appliedAt) {
    }

    public record Page(String next) {
    }
}
