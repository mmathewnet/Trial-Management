package com.cip.controlplane.job.infrastructure;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.job.domain.JobStatus;

import tools.jackson.databind.json.JsonMapper;

/** Writes {@code control.jobs} with bound parameters only (plan section 10). */
@Repository
class JdbcJobRepository implements JobRepository {

    private static final String INSERT = """
            INSERT INTO control.jobs (id, type, tenant_id, status, payload, attempts, run_after, created_at, trace_id)
            VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcJobRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void add(Job job) {
        jdbc.sql(INSERT)
                .params(job.id(), job.type(), job.tenantId(), job.status().name(), json.writeValueAsString(job.payload()),
                        job.attempts(), utc(job.runAfter()), utc(job.createdAt()), job.traceId())
                .update();
    }

    @Override
    public Optional<Job> findLatestForTenant(UUID tenantId) {
        return jdbc.sql("""
                SELECT id, type, tenant_id, status, payload, attempts, run_after, created_at, trace_id
                FROM control.jobs WHERE tenant_id = ? ORDER BY created_at DESC, id DESC LIMIT 1
                """)
                .param(tenantId)
                .query((rs, n) -> new Job(
                        rs.getObject("id", UUID.class),
                        rs.getString("type"),
                        rs.getObject("tenant_id", UUID.class),
                        JobStatus.valueOf(rs.getString("status")),
                        readPayload(rs.getString("payload")),
                        rs.getInt("attempts"),
                        rs.getObject("run_after", OffsetDateTime.class).toInstant(),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getString("trace_id")))
                .optional();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readPayload(String payload) {
        return json.readValue(payload, Map.class);
    }

    private static OffsetDateTime utc(java.time.Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
