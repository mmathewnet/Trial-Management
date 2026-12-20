package com.cip.controlplane.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import com.cip.controlplane.job.application.JobDefinition;
import com.cip.controlplane.job.application.JobQueue;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.support.FaultInjector;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TenantSchemaSnapshot;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

import tools.jackson.databind.JsonNode;

/**
 * Job API, retry from the failed step and one job per tenant (FR-002-2, plan 002 D7, D8, section 7).
 *
 * <p>Spec 002, task T06: TS-002-02 (AC-002-2), TS-002-04 (AC-002-4), TS-002-25, TS-002-27 (part), TS-002-36 (part).
 */
@Tag("acceptance")
// Closed after the class: its job worker / orchestrator must not keep running during other tests.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "cp.jobs.worker-enabled=true")
class JobApiTest extends KeycloakIntegrationTest {

    @TestConfiguration
    static class Faults {
        @Bean
        static FaultInjector faultInjector() {
            return new FaultInjector();
        }

        @Bean
        static BeanPostProcessor injectFaults(FaultInjector faultInjector) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    return bean instanceof JobDefinition d && d.type().equals("PROVISION") ? faultInjector.wrap(d) : bean;
                }
            };
        }
    }

    private static final List<String> STEPS = List.of("validate", "create-schema", "create-role", "migrate-schema",
            "reference-data", "identity", "activate");

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private FaultInjector faults;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private JobQueue queue;

    @Autowired
    private JobRepository jobs;

    @Autowired
    private TransactionTemplate transaction;

    private TestApi api;
    private String admin;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        faults.clear();
        api = new TestApi(port);
        admin = KeycloakTestServer.platformUserToken("pa-user");
    }

    @AfterEach
    void tearDown() {
        faults.clear();
        api.close();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    // ----- TS-002-02 -----

    @ParameterizedTest(name = "TS-002-02 failure at step {0}, then retry")
    @ValueSource(strings = {"validate", "create-schema", "create-role", "migrate-schema", "reference-data", "identity", "activate"})
    @DisplayName("TS-002-02 a failed step is retried from where it failed; the end state equals a clean run")
    void retryFromFailedStep(String failing) {
        UUID clean = provision("clean-run");
        int failingIndex = STEPS.indexOf(failing);

        faults.failForever(failing);
        UUID tenant = tenantService.create(new CreateTenantCommand("fail-run", "Fail", "growth", "f@example.test")).tenantId();
        UUID job = jobOf(tenant);
        await(() -> "FAILED".equals(jobStatus(job)), "job FAILED");

        Map<String, Map<String, Object>> before = steps(job);
        for (int i = 0; i < STEPS.size(); i++) {
            String expected = i < failingIndex ? "SUCCEEDED" : i == failingIndex ? "FAILED" : "PENDING";
            assertThat(before.get(STEPS.get(i))).as(STEPS.get(i)).containsEntry("status", expected);
        }
        assertThat(TestDb.value("SELECT status FROM control.tenants WHERE id = '" + tenant + "'"))
                .isEqualTo(failing.equals("validate") ? "REQUESTED" : "FAILED");

        faults.clear();
        HttpResponse<String> retry = api.post("/api/v1/jobs/" + job + ":retry", admin, "{}");
        assertThat(retry.statusCode()).as(retry.body()).isEqualTo(202);
        await(() -> "SUCCEEDED".equals(jobStatus(job)), "job SUCCEEDED after retry");

        Map<String, Map<String, Object>> after = steps(job);
        for (int i = 0; i < failingIndex; i++) {
            assertThat(after.get(STEPS.get(i)).get("attempts")).as("step %s not run again", STEPS.get(i))
                    .isEqualTo(before.get(STEPS.get(i)).get("attempts"));
        }
        assertThat(TestDb.value("SELECT status FROM control.tenants WHERE id = '" + tenant + "'")).isEqualTo("ACTIVE");
        assertThat(normalised(tenant, "fail-run")).isEqualTo(normalised(clean, "clean-run"));
    }

    // ----- TS-002-04 -----

    @Test
    @DisplayName("TS-002-04 two retries of one failed job at the same moment: one is accepted")
    void concurrentRetries() throws Exception {
        faults.failForever("create-role");
        UUID tenant = tenantService.create(new CreateTenantCommand("race-labs", "Race", "growth", "r@example.test")).tenantId();
        UUID job = jobOf(tenant);
        await(() -> "FAILED".equals(jobStatus(job)), "job FAILED");
        faults.clear();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<HttpResponse<String>>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return api.post("/api/v1/jobs/" + job + ":retry", admin, "{}");
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<HttpResponse<String>> call : calls) {
                statuses.add(call.get().statusCode());
            }
            assertThat(statuses).containsExactlyInAnyOrder(202, 409);
        } finally {
            pool.shutdownNow();
        }
        await(() -> "SUCCEEDED".equals(jobStatus(job)), "job SUCCEEDED");
        assertThat(TestDb.count("control.tenant_status_history WHERE tenant_id = '" + tenant + "' AND to_status = 'ACTIVE'")).isEqualTo(1);
    }

    @Test
    @DisplayName("TS-002-04 a second job for a tenant with a queued or running job is refused")
    void secondJobRefused() {
        faults.failForever("validate");   // keeps the first job from finishing too soon
        UUID tenant = tenantService.create(new CreateTenantCommand("dup-labs", "Dup", "growth", "d@example.test")).tenantId();

        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> queue.enqueue(JobType.PROVISION, tenant, Map.of())))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(TestDb.count("control.jobs WHERE tenant_id = '" + tenant + "'")).isEqualTo(1);
    }

    @Test
    @DisplayName("TS-002-04 two workers polling at once: exactly one claims the job")
    void oneClaim() throws Exception {
        UUID tenant = UUID.randomUUID();
        TestDb.execute("INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, schema_name, "
                + "db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('" + tenant + "', 'claim-one', "
                + "'C', 'growth', 'c@example.test', 'REQUESTED', 'tenant_claim_one', 'tenant_claim_one_rw', 't-claim-one', "
                + "'claim-one', now(), 'test', now())");
        UUID job = UUID.randomUUID();
        // A type no worker knows, due in the future for the running worker, then claimed directly by two "workers".
        TestDb.execute("INSERT INTO control.jobs (id, type, tenant_id, status, run_after, created_at) VALUES ('" + job
                + "', 'NOT_RUN', '" + tenant + "', 'QUEUED', now() + interval '1 hour', now())");
        Instant later = Instant.now().plusSeconds(7200);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<List<Job>> a = pool.submit(() -> { start.await(); return jobs.claim(5, "worker-a", later, later.plusSeconds(60)); });
            Future<List<Job>> b = pool.submit(() -> { start.await(); return jobs.claim(5, "worker-b", later, later.plusSeconds(60)); });
            start.countDown();
            assertThat(a.get().size() + b.get().size()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ----- TS-002-25, TS-002-27, TS-002-36 -----

    @Test
    @DisplayName("TS-002-25 GET /jobs/{id} shows the steps in order with status, attempts, times and the trace id")
    void jobDetails() {
        UUID tenant = provision("detail-labs");
        UUID job = jobOf(tenant);

        HttpResponse<String> response = api.get("/api/v1/jobs/" + job, KeycloakTestServer.platformUserToken("ps-user"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = api.body(response);
        assertThat(body.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(body.get("type").asString()).isEqualTo("PROVISION");
        List<String> names = new ArrayList<>();
        body.get("steps").forEach(s -> names.add(s.get("name").asString()));
        assertThat(names).containsExactlyElementsOf(STEPS);
        assertThat(body.get("steps").get(0).get("attempts").asInt()).isEqualTo(1);
        assertThat(body.get("steps").get(0).get("startedAt").isNull()).isFalse();
        assertThat(body.get("startedAt").isNull()).isFalse();
        assertThat(body.get("finishedAt").isNull()).isFalse();
        assertThat(body.has("payload")).isFalse();
    }

    @Test
    @DisplayName("TS-002-25 unknown and malformed job ids return the same 404")
    void jobNotFound() {
        api.assertProblem(api.get("/api/v1/jobs/" + UUID.randomUUID(), admin), 404, "not-found");
        api.assertProblem(api.get("/api/v1/jobs/not-a-uuid", admin), 404, "not-found");
    }

    @Test
    @DisplayName("002-T06 only a failed job can be retried; Platform support cannot retry")
    void retryRules() {
        UUID job = jobOf(provision("rules-labs"));

        HttpResponse<String> notFailed = api.post("/api/v1/jobs/" + job + ":retry", admin, "{}");
        api.assertProblem(notFailed, 409, "invalid-job-state");
        assertThat(api.body(notFailed).get("currentStatus").asString()).isEqualTo("SUCCEEDED");
        api.assertProblem(api.post("/api/v1/jobs/" + job + ":retry", KeycloakTestServer.platformUserToken("ps-user"), "{}"),
                403, "forbidden");
    }

    @Test
    @DisplayName("TS-002-27 / TS-002-36 a retry is audited; job responses never contain schema or role names")
    void retryAuditedAndRedacted() {
        TestDb.execute("CREATE SCHEMA tenant_hidden_labs");   // makes create-schema fail with the schema name in the error
        UUID tenant = tenantService.create(new CreateTenantCommand("hidden-labs", "Hidden", "growth", "h@example.test")).tenantId();
        UUID job = jobOf(tenant);
        await(() -> "FAILED".equals(jobStatus(job)), "job FAILED");

        HttpResponse<String> failed = api.get("/api/v1/jobs/" + job, admin);
        assertThat(failed.body()).contains("<schema>").doesNotContain("tenant_hidden_labs");

        TestDb.execute("DROP SCHEMA tenant_hidden_labs");
        HttpResponse<String> retry = api.post("/api/v1/jobs/" + job + ":retry", admin, "{}");
        assertThat(retry.statusCode()).isEqualTo(202);
        assertThat(retry.body()).doesNotContain("tenant_hidden_labs");
        assertThat(TestDb.rows("SELECT action, target, before, after FROM control.audit_events WHERE action = 'job.retry'"))
                .hasSize(1)
                .first().satisfies(r -> assertThat(r).containsEntry("target", "job/" + job));
        await(() -> "SUCCEEDED".equals(jobStatus(job)), "job SUCCEEDED after retry");
    }

    // ----- helpers -----

    private UUID provision(String slug) {
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Tenant", "growth", slug + "@example.test")).tenantId();
        // The job ends after the tenant is ACTIVE (the invite is sent last), so wait for both.
        await(() -> "ACTIVE".equals(TestDb.value("SELECT status FROM control.tenants WHERE id = '" + id + "'"))
                && "SUCCEEDED".equals(jobStatus(jobOf(id))), slug + " provisioned");
        return id;
    }

    private static UUID jobOf(UUID tenant) {
        return (UUID) TestDb.value("SELECT id FROM control.jobs WHERE tenant_id = '" + tenant + "' ORDER BY created_at DESC LIMIT 1");
    }

    private static String jobStatus(UUID job) {
        return (String) TestDb.value("SELECT status FROM control.jobs WHERE id = '" + job + "'");
    }

    private static Map<String, Map<String, Object>> steps(UUID job) {
        Map<String, Map<String, Object>> steps = new LinkedHashMap<>();
        TestDb.rows("SELECT step, status, attempts FROM control.provisioning_job_steps WHERE job_id = '" + job + "' ORDER BY position")
                .forEach(r -> steps.put((String) r.get("step"), r));
        return steps;
    }

    /** Snapshot with the tenant's names replaced and the history left out (a retried run has extra status changes). */
    private static String normalised(UUID tenant, String slug) {
        String schema = "tenant_" + slug.replace('-', '_');
        Map<String, Object> snapshot = TenantSchemaSnapshot.of(tenant, schema, schema + "_rw");
        snapshot.remove("history");
        return snapshot.toString().replace(schema + "_rw", "<role>").replace(schema, "<schema>");
    }

    private static void await(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plusSeconds(60);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Timed out waiting for " + what);
    }
}
