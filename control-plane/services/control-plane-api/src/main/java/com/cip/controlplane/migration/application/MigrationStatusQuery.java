package com.cip.controlplane.migration.application;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.shared.error.FieldError;
import com.cip.controlplane.shared.error.ValidationException;

/**
 * {@code GET /migrations/status} (plan 002 section 7): latest version, tenants per version, and a page of tenants
 * ordered by slug, optionally filtered by version and status. Read-only query on {@code control}.
 */
@Service
public class MigrationStatusQuery {

    private static final Set<String> STATUSES = Set.of("CURRENT", "MIGRATING", "MIGRATION_FAILED");

    private final JdbcClient jdbc;
    private final SchemaMigrator migrator;

    public MigrationStatusQuery(JdbcClient jdbc, SchemaMigrator migrator) {
        this.jdbc = jdbc;
        this.migrator = migrator;
    }

    @Transactional(readOnly = true)
    public MigrationStatus status(String version, String status, String pageSize, String after) {
        List<FieldError> errors = new ArrayList<>();
        Integer versionFilter = parseInt(version, "version", 1, Integer.MAX_VALUE, errors);
        Integer size = pageSize == null ? 25 : parseInt(pageSize, "page[size]", 1, 100, errors);
        if (status != null && !STATUSES.contains(status)) {
            errors.add(new FieldError("status", "must be one of CURRENT, MIGRATING, MIGRATION_FAILED"));
        }
        String afterSlug = null;
        if (after != null) {
            try {
                afterSlug = new String(Base64.getUrlDecoder().decode(after), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                errors.add(new FieldError("page[after]", "is not a valid cursor"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }

        Map<Integer, Long> counts = new LinkedHashMap<>();
        jdbc.sql("SELECT version, count(*) AS n FROM control.tenant_schema_versions GROUP BY version ORDER BY version")
                .query((rs, n) -> counts.put(rs.getInt("version"), rs.getLong("n"))).list();

        StringBuilder sql = new StringBuilder("""
                SELECT t.id, t.slug, v.version, v.status, v.applied_at
                FROM control.tenant_schema_versions v JOIN control.tenants t ON t.id = v.tenant_id WHERE true""");
        List<Object> params = new ArrayList<>();
        if (versionFilter != null) {
            sql.append(" AND v.version = ?");
            params.add(versionFilter);
        }
        if (status != null) {
            sql.append(" AND v.status = ?");
            params.add(status);
        }
        if (afterSlug != null) {
            sql.append(" AND t.slug > ?");
            params.add(afterSlug);
        }
        sql.append(" ORDER BY t.slug LIMIT ?");
        params.add(size + 1);
        List<MigrationStatus.Item> rows = jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new MigrationStatus.Item(rs.getObject("id", UUID.class), rs.getString("slug"),
                        rs.getInt("version"), rs.getString("status"), rs.getObject("applied_at", OffsetDateTime.class).toInstant()))
                .list();
        boolean more = rows.size() > size;
        List<MigrationStatus.Item> page = more ? rows.subList(0, size) : rows;
        String next = more ? Base64.getUrlEncoder().withoutPadding()
                .encodeToString(page.get(page.size() - 1).slug().getBytes(StandardCharsets.UTF_8)) : null;
        return new MigrationStatus(migrator.latestVersion(), counts, page, new MigrationStatus.Page(next));
    }

    private static Integer parseInt(String text, String field, int min, int max, List<FieldError> errors) {
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            if (value >= min && value <= max) {
                return value;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        errors.add(new FieldError(field, "must be a number from " + min + (max == Integer.MAX_VALUE ? "" : " to " + max)));
        return null;
    }
}
