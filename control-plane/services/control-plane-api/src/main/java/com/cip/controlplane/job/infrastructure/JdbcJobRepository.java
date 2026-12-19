package com.cip.controlplane.job.infrastructure;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;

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

    private static OffsetDateTime utc(java.time.Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
