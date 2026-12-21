package com.cip.controlplane.job.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.job.domain.JobSearch;
import com.cip.controlplane.job.domain.JobStatus;
import com.cip.controlplane.job.domain.JobStep;
import com.cip.controlplane.job.domain.StepStatus;

import tools.jackson.databind.json.JsonMapper;

/** {@code control.jobs} and {@code control.provisioning_job_steps}, with bound parameters only. */
@Repository
class JdbcJobRepository implements JobRepository {

    private static final String COLUMNS = "id, type, tenant_id, status, payload, attempts, run_after, created_at, "
            + "trace_id, steps, locked_by, lease_until, last_error, started_at, finished_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcJobRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void add(Job job) {
        jdbc.sql("""
                INSERT INTO control.jobs (id, type, tenant_id, status, payload, attempts, run_after, created_at, trace_id, steps)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?::jsonb)
                """)
                .params(job.id(), job.type(), job.tenantId(), job.status().name(), json.writeValueAsString(job.payload()),
                        job.attempts(), utc(job.runAfter()), utc(job.createdAt()), job.traceId(),
                        json.writeValueAsString(job.steps()))
                .update();
        for (int i = 0; i < job.steps().size(); i++) {
            jdbc.sql("INSERT INTO control.provisioning_job_steps (job_id, step, position, status) VALUES (?, ?, ?, 'PENDING')")
                    .params(job.id(), job.steps().get(i), i + 1)
                    .update();
        }
    }

    @Override
    public Optional<Job> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM control.jobs WHERE id = ?").param(id).query(this::map).optional();
    }

    @Override
    public Optional<Job> findLatestForTenant(UUID tenantId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM control.jobs WHERE tenant_id = ? ORDER BY created_at DESC, id DESC LIMIT 1")
                .param(tenantId).query(this::map).optional();
    }

    @Override
    public List<Job> search(JobSearch search) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM control.jobs WHERE true");
        List<Object> params = new ArrayList<>();
        if (search.tenantId() != null) {
            sql.append(" AND tenant_id = ?");
            params.add(search.tenantId());
        }
        if (search.type() != null) {
            sql.append(" AND type = ?");
            params.add(search.type());
        }
        if (search.status() != null) {
            sql.append(" AND status = ?");
            params.add(search.status().name());
        }
        if (search.beforeCreatedAt() != null) {
            sql.append(" AND (created_at, id) < (?, ?)");
            params.add(utc(search.beforeCreatedAt()));
            params.add(search.beforeId());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ?");
        params.add(search.limit());
        return jdbc.sql(sql.toString()).params(params).query(this::map).list();
    }

    @Override
    public List<Job> claim(int max, String worker, Instant now, Instant leaseUntil) {
        if (max <= 0) {
            return List.of();
        }
        return jdbc.sql("""
                UPDATE control.jobs
                SET status = 'RUNNING', locked_by = ?, lease_until = ?, attempts = attempts + 1,
                    started_at = coalesce(started_at, ?)
                WHERE id IN (
                  SELECT id FROM control.jobs
                  WHERE (status = 'QUEUED' AND run_after <= ?) OR (status = 'RUNNING' AND lease_until < ?)
                  ORDER BY run_after, created_at
                  FOR UPDATE SKIP LOCKED
                  LIMIT ?)
                """ + "RETURNING " + COLUMNS)
                .params(worker, utc(leaseUntil), utc(now), utc(now), utc(now), max)
                .query(this::map)
                .list()
                .stream()
                // RETURNING does not keep the subquery's order.
                .sorted(java.util.Comparator.comparing(Job::runAfter).thenComparing(Job::createdAt))
                .toList();
    }

    @Override
    public void renewLease(Collection<UUID> jobIds, String worker, Instant leaseUntil) {
        for (UUID id : jobIds) {
            jdbc.sql("UPDATE control.jobs SET lease_until = ? WHERE id = ? AND locked_by = ? AND status = 'RUNNING'")
                    .params(utc(leaseUntil), id, worker)
                    .update();
        }
    }

    @Override
    public List<JobStep> findSteps(UUID jobId) {
        return jdbc.sql("""
                SELECT job_id, step, position, status, attempts, error, started_at, finished_at
                FROM control.provisioning_job_steps WHERE job_id = ? ORDER BY position
                """)
                .param(jobId)
                .query((rs, n) -> new JobStep(rs.getObject("job_id", UUID.class), rs.getString("step"),
                        rs.getInt("position"), StepStatus.valueOf(rs.getString("status")), rs.getInt("attempts"),
                        rs.getString("error"), instant(rs, "started_at"), instant(rs, "finished_at")))
                .list();
    }

    @Override
    public void startStep(UUID jobId, String step, Instant now) {
        jdbc.sql("""
                UPDATE control.provisioning_job_steps
                SET status = 'RUNNING', attempts = attempts + 1, started_at = ?, finished_at = NULL
                WHERE job_id = ? AND step = ?
                """)
                .params(utc(now), jobId, step)
                .update();
    }

    @Override
    public void finishStep(UUID jobId, String step, StepStatus status, String note, Instant now) {
        // A step that succeeds after a failed attempt keeps that attempt's error: operators see why it was retried.
        jdbc.sql("""
                UPDATE control.provisioning_job_steps SET status = ?, error = coalesce(?, error), finished_at = ?
                WHERE job_id = ? AND step = ?
                """)
                .params(status.name(), note, utc(now), jobId, step)
                .update();
    }

    @Override
    public void finishJob(UUID jobId, JobStatus status, String lastError, Instant now) {
        jdbc.sql("""
                UPDATE control.jobs SET status = ?, last_error = ?, finished_at = ?, locked_by = NULL, lease_until = NULL
                WHERE id = ?
                """)
                .params(status.name(), lastError, utc(now), jobId)
                .update();
    }

    @Override
    public void setTraceId(UUID jobId, String traceId) {
        jdbc.sql("UPDATE control.jobs SET trace_id = ? WHERE id = ?").params(traceId, jobId).update();
    }

    @Override
    public Optional<Job> lockForRetry(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM control.jobs WHERE id = ? FOR UPDATE").param(id).query(this::map).optional();
    }

    @Override
    public void requeue(UUID id, Instant now) {
        jdbc.sql("""
                UPDATE control.provisioning_job_steps SET status = 'PENDING', finished_at = NULL
                WHERE job_id = ? AND status IN ('FAILED', 'RUNNING')
                """).param(id).update();
        jdbc.sql("""
                UPDATE control.jobs SET status = 'QUEUED', run_after = ?, last_error = NULL, finished_at = NULL,
                    locked_by = NULL, lease_until = NULL
                WHERE id = ?
                """).params(utc(now), id).update();
    }

    private Job map(ResultSet rs, int rowNum) throws SQLException {
        return new Job(
                rs.getObject("id", UUID.class),
                rs.getString("type"),
                rs.getObject("tenant_id", UUID.class),
                JobStatus.valueOf(rs.getString("status")),
                readMap(rs.getString("payload")),
                rs.getInt("attempts"),
                instant(rs, "run_after"),
                instant(rs, "created_at"),
                rs.getString("trace_id"),
                readList(rs.getString("steps")),
                rs.getString("locked_by"),
                instant(rs, "lease_until"),
                rs.getString("last_error"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMap(String text) {
        return json.readValue(text, Map.class);
    }

    private List<String> readList(String text) {
        List<String> steps = new ArrayList<>();
        json.readTree(text).forEach(node -> steps.add(node.asString()));
        return steps;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
