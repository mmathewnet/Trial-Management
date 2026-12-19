package com.cip.controlplane.job;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionTemplate;

import com.cip.controlplane.job.application.JobQueue;
import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;

/**
 * The job worker with a test-only job type (FR-002-2, -3, -4; plan 002 D7, D8, D13).
 *
 * <p>Spec 002, task T04: TS-002-10, TS-002-12, TS-002-13, TS-002-24 (part).
 */
// Closed after the class: its job worker / orchestrator must not keep running during other tests.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = "cp.jobs.worker-enabled=true")
class JobWorkerTest extends PostgresIntegrationTest {

    @TestConfiguration
    static class TestJob {
        @Bean
        TestSteps testSteps() {
            return new TestSteps();
        }
    }

    @Autowired
    private TestSteps steps;

    @Autowired
    private JobQueue queue;

    @Autowired
    private TransactionTemplate transaction;

    private UUID tenant;

    @BeforeEach
    void setUp() throws Exception {
        PostgresTestDatabase.truncateControlTables();
        steps.reset();
        tenant = JobTestData.insertTenant("worker-labs");
    }

    @Test
    @DisplayName("002-T04 a job runs its steps in order and succeeds")
    void runsSteps() {
        UUID job = enqueue();

        awaitStatus(job, "SUCCEEDED");
        assertThat(stepStatuses(job)).containsExactly("s1:SUCCEEDED:1", "s2:SUCCEEDED:1", "s3:SUCCEEDED:1");
        // Clock resolution on some systems can give two calls the same instant; order is what matters.
        assertThat(steps.calls("s1").get(0)).isBeforeOrEqualTo(steps.calls("s2").get(0));
        assertThat(steps.calls("s2").get(0)).isBeforeOrEqualTo(steps.calls("s3").get(0));
    }

    @Test
    @DisplayName("TS-002-12 a step that fails twice then succeeds: 3 attempts, waits follow the backoff")
    void retriesWithBackoff() {
        steps.failTimes("s2", 2, "temporary failure");
        UUID job = enqueue();

        awaitStatus(job, "SUCCEEDED");
        assertThat(stepStatuses(job)).contains("s2:SUCCEEDED:3");
        List<Instant> calls = steps.calls("s2");
        assertThat(calls).hasSize(3);
        // Backoff 50 ms and 100 ms with ±20 % jitter (test settings).
        assertThat(Duration.between(calls.get(0), calls.get(1))).isGreaterThanOrEqualTo(Duration.ofMillis(40));
        assertThat(Duration.between(calls.get(1), calls.get(2))).isGreaterThanOrEqualTo(Duration.ofMillis(80));
    }

    @Test
    @DisplayName("002-T04 a step failing every attempt fails the job; later steps stay PENDING; onFailed runs once")
    void failsForGood() {
        steps.failTimes("s2", 99, "permanent failure");
        UUID job = enqueue();

        awaitStatus(job, "FAILED");
        assertThat(stepStatuses(job)).containsExactly("s1:SUCCEEDED:1", "s2:FAILED:4", "s3:PENDING:0");
        assertThat(steps.calls("s3")).isEmpty();
        assertThat(steps.failedErrors()).hasSize(1);
        assertThat((String) job(job).get("last_error")).startsWith("s2: ").contains("permanent failure");
        assertThat(job(job)).containsEntry("locked_by", null).containsEntry("lease_until", null);
    }

    @Test
    @DisplayName("TS-002-13 / TS-002-24 step rows record times, attempts and a redacted error")
    void stepRecords() {
        steps.redact(List.of("tenant_worker_labs", "tenant_worker_labs_rw"));
        steps.failTimes("s1", 1, "permission denied for schema tenant_worker_labs (role tenant_worker_labs_rw)");
        UUID job = enqueue();

        awaitStatus(job, "SUCCEEDED");
        Map<String, Object> s1 = TestDb.rows("SELECT * FROM control.provisioning_job_steps WHERE job_id = '" + job
                + "' AND step = 's1'").get(0);
        assertThat(s1).containsEntry("status", "SUCCEEDED").containsEntry("attempts", 2);
        assertThat(s1.get("started_at")).isNotNull();
        assertThat(s1.get("finished_at")).isNotNull();
        assertThat((String) s1.get("error")).isEqualTo(
                "IllegalStateException: permission denied for schema <schema> (role <role>)");
    }

    @Test
    @DisplayName("002-T04 a skipped step is recorded with its reason and the job still succeeds")
    void skippedStep() {
        steps.skip("s3", "identity not configured");
        UUID job = enqueue();

        awaitStatus(job, "SUCCEEDED");
        assertThat(TestDb.rows("SELECT status, error FROM control.provisioning_job_steps WHERE job_id = '" + job
                + "' AND step = 's3'").get(0)).containsEntry("status", "SKIPPED").containsEntry("error", "identity not configured");
    }

    @Test
    @DisplayName("002-T04 a job of an unknown type fails with a clear error")
    void unknownType() {
        UUID job = transaction.execute(s -> queue.enqueue("NO_SUCH_TYPE", tenant, Map.of()));

        awaitStatus(job, "FAILED");
        assertThat((String) job(job).get("last_error")).contains("No definition for job type NO_SUCH_TYPE");
    }

    @Test
    @DisplayName("TS-002-10 a job whose worker died (lease expired) is resumed at its current step")
    void resumesAfterLeaseExpiry() {
        UUID job = UUID.randomUUID();
        TestDb.execute("INSERT INTO control.jobs (id, type, tenant_id, status, payload, attempts, run_after, created_at, "
                + "started_at, steps, locked_by, lease_until) VALUES ('" + job + "', '" + TestSteps.TYPE + "', '" + tenant
                + "', 'RUNNING', '{}', 1, now(), now(), now(), '[\"s1\",\"s2\",\"s3\"]', 'dead-worker', now() - interval '1 minute')");
        TestDb.execute("INSERT INTO control.provisioning_job_steps (job_id, step, position, status, attempts) VALUES "
                + "('" + job + "', 's1', 1, 'SUCCEEDED', 1), ('" + job + "', 's2', 2, 'RUNNING', 1), ('" + job + "', 's3', 3, 'PENDING', 0)");

        awaitStatus(job, "SUCCEEDED");
        assertThat(steps.calls("s1")).as("finished step not run again").isEmpty();
        assertThat(steps.calls("s2")).hasSize(1);
        assertThat(stepStatuses(job)).containsExactly("s1:SUCCEEDED:1", "s2:SUCCEEDED:2", "s3:SUCCEEDED:1");
        assertThat(job(job)).containsEntry("attempts", 2);
    }

    // ----- helpers -----

    private UUID enqueue() {
        return transaction.execute(s -> queue.enqueue(TestSteps.TYPE, tenant, Map.of()));
    }

    private static Map<String, Object> job(UUID id) {
        return TestDb.rows("SELECT * FROM control.jobs WHERE id = '" + id + "'").get(0);
    }

    private static List<String> stepStatuses(UUID job) {
        return TestDb.rows("SELECT step, status, attempts FROM control.provisioning_job_steps WHERE job_id = '" + job
                + "' ORDER BY position").stream().map(r -> r.get("step") + ":" + r.get("status") + ":" + r.get("attempts")).toList();
    }

    private static void awaitStatus(UUID job, String status) {
        await(() -> status.equals(job(job).get("status")), "job " + job + " to be " + status);
    }

    static void await(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plusSeconds(20);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Timed out waiting for " + what);
    }
}
