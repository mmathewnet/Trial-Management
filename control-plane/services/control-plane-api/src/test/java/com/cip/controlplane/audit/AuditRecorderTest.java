package com.cip.controlplane.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import com.cip.controlplane.audit.application.AuditEntry;
import com.cip.controlplane.audit.application.AuditRecorder;
import com.cip.controlplane.audit.application.AuditResult;
import com.cip.controlplane.job.application.JobQueue;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;

/**
 * Audit events and jobs are written in the caller's transaction and roll back with it (spec 009 FR-009-2,
 * plan section 6). Both refuse to run outside a transaction.
 *
 * <p>Spec 001, task T08 (AC-001-7 mechanism).
 */
@SpringBootTest
class AuditRecorderTest extends PostgresIntegrationTest {

    static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private AuditRecorder auditRecorder;

    @Autowired
    private JobQueue jobQueue;

    @Autowired
    private TransactionTemplate transaction;

    private UUID tenantId;

    @BeforeEach
    void freshState() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        tenantId = insertTenantAsSuperuser();
        MDC.put("request_id", "req-t08");
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    // ----- audit -----

    @Test
    @DisplayName("T08 an audit event is written with every field in a committed transaction")
    void auditCommitted() throws SQLException {
        UUID id = transaction.execute(status -> auditRecorder.record(new AuditEntry(
                "tenant.suspend", "tenant/" + tenantId, tenantId,
                Map.of("status", "ACTIVE"), Map.of("status", "SUSPENDED"), AuditResult.SUCCESS)));

        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT * FROM control.audit_events WHERE id = '" + id + "'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("occurred_at", java.time.OffsetDateTime.class).toInstant()).isEqualTo(NOW);
            assertThat(rs.getString("actor")).isEqualTo("system");
            assertThat(rs.getString("actor_realm")).isEqualTo("internal");
            assertThat(rs.getObject("tenant_id")).isEqualTo(tenantId);
            assertThat(rs.getString("action")).isEqualTo("tenant.suspend");
            assertThat(rs.getString("target")).isEqualTo("tenant/" + tenantId);
            assertThat(rs.getString("before")).isEqualTo("{\"status\": \"ACTIVE\"}");
            assertThat(rs.getString("after")).isEqualTo("{\"status\": \"SUSPENDED\"}");
            assertThat(rs.getString("result")).isEqualTo("SUCCESS");
            assertThat(rs.getString("request_id")).isEqualTo("req-t08");
        }
    }

    @Test
    @DisplayName("T08 an audit event rolls back with the caller's transaction")
    void auditRolledBack() throws SQLException {
        transaction.executeWithoutResult(status -> {
            auditRecorder.record(new AuditEntry("tenant.create", "tenant/x", tenantId, null, null, AuditResult.SUCCESS));
            status.setRollbackOnly();
        });

        assertThat(count("control.audit_events")).isZero();
    }

    @Test
    @DisplayName("T08 recording an audit event outside a transaction is refused")
    void auditNeedsTransaction() throws SQLException {
        assertThatThrownBy(() -> auditRecorder.record(
                new AuditEntry("tenant.create", "tenant/x", tenantId, null, null, AuditResult.SUCCESS)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(count("control.audit_events")).isZero();
    }

    // ----- jobs -----

    @Test
    @DisplayName("T08 a job is enqueued as QUEUED in a committed transaction")
    void jobCommitted() throws SQLException {
        UUID id = transaction.execute(status -> jobQueue.enqueue(JobType.PROVISION, tenantId, Map.of("attempt", 1)));

        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT * FROM control.jobs WHERE id = '" + id + "'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("type")).isEqualTo("PROVISION");
            assertThat(rs.getObject("tenant_id")).isEqualTo(tenantId);
            assertThat(rs.getString("status")).isEqualTo("QUEUED");
            assertThat(rs.getString("payload")).isEqualTo("{\"attempt\": 1}");
            assertThat(rs.getInt("attempts")).isZero();
            assertThat(rs.getObject("run_after", java.time.OffsetDateTime.class).toInstant()).isEqualTo(NOW);
            assertThat(rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()).isEqualTo(NOW);
            assertThat(rs.getObject("started_at")).isNull();
        }
    }

    @Test
    @DisplayName("T08 a job rolls back with the caller's transaction")
    void jobRolledBack() throws SQLException {
        transaction.executeWithoutResult(status -> {
            jobQueue.enqueue(JobType.PROVISION, tenantId, Map.of());
            status.setRollbackOnly();
        });

        assertThat(count("control.jobs")).isZero();
    }

    @Test
    @DisplayName("T08 enqueuing a job outside a transaction is refused")
    void jobNeedsTransaction() throws SQLException {
        assertThatThrownBy(() -> jobQueue.enqueue(JobType.PROVISION, tenantId, Map.of()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(count("control.jobs")).isZero();
    }

    @Test
    @DisplayName("T08 a failure after audit and job writes rolls back both")
    void failureRollsBackAuditAndJob() throws SQLException {
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            auditRecorder.record(new AuditEntry("tenant.create", "tenant/x", tenantId, null, null, AuditResult.SUCCESS));
            jobQueue.enqueue(JobType.PROVISION, tenantId, Map.of());
            throw new IllegalStateException("later step failed");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(count("control.audit_events")).isZero();
        assertThat(count("control.jobs")).isZero();
    }

    // ----- helpers -----

    private static UUID insertTenantAsSuperuser() throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = PostgresTestDatabase.connectAsSuperuser(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, "
                    + "schema_name, db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('"
                    + id + "', 'acme-labs', 'Acme Labs', 'starter', 'admin@example.test', 'ACTIVE', "
                    + "'tenant_acme_labs', 'tenant_acme_labs_rw', 't-acme-labs', 'acme-labs', now(), 'test', now())");
        }
        return id;
    }

    private static long count(String table) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT count(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
