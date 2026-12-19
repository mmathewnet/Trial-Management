package com.cip.controlplane.job;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;
import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;

/**
 * Claiming jobs (FR-002-4, plan 002 section 3). The worker is off; the repository is called directly.
 *
 * <p>Spec 002, task T04: TS-002-11.
 */
@SpringBootTest
class JobClaimTest extends PostgresIntegrationTest {

    @Autowired
    private JobRepository jobs;

    private final List<UUID> due = new ArrayList<>();
    private UUID future;

    @BeforeEach
    void setUp() throws Exception {
        PostgresTestDatabase.truncateControlTables();
        due.clear();
        for (int i = 0; i < 6; i++) {
            UUID tenant = JobTestData.insertTenant("claim-" + (char) ('a' + i) + "xx");
            UUID job = UUID.randomUUID();
            TestDb.execute("INSERT INTO control.jobs (id, type, tenant_id, status, run_after, created_at) VALUES ('" + job
                    + "', 'TEST_JOB', '" + tenant + "', 'QUEUED', now() - interval '" + (60 - i) + " seconds', now())");
            due.add(job);
        }
        UUID tenant = JobTestData.insertTenant("claim-future");
        future = UUID.randomUUID();
        TestDb.execute("INSERT INTO control.jobs (id, type, tenant_id, status, run_after, created_at) VALUES ('" + future
                + "', 'TEST_JOB', '" + tenant + "', 'QUEUED', now() + interval '1 hour', now())");
    }

    @Test
    @DisplayName("TS-002-11 jobs are claimed oldest first; a job not yet due is left alone")
    void oldestFirst() {
        List<Job> claimed = jobs.claim(3, "w1", Instant.now(), Instant.now().plusSeconds(60));

        assertThat(claimed).extracting(Job::id).containsExactly(due.get(0), due.get(1), due.get(2));
        assertThat(claimed).allSatisfy(j -> {
            assertThat(j.status().name()).isEqualTo("RUNNING");
            assertThat(j.lockedBy()).isEqualTo("w1");
            assertThat(j.attempts()).isEqualTo(1);
        });
        assertThat(jobs.claim(10, "w1", Instant.now(), Instant.now().plusSeconds(60))).extracting(Job::id)
                .doesNotContain(future).hasSize(3);
    }

    @Test
    @DisplayName("TS-002-11 two workers claiming at the same moment never get the same job")
    void skipLocked() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<List<Job>> a = pool.submit(() -> {
                start.await();
                return jobs.claim(4, "wa", Instant.now(), Instant.now().plusSeconds(60));
            });
            Future<List<Job>> b = pool.submit(() -> {
                start.await();
                return jobs.claim(4, "wb", Instant.now(), Instant.now().plusSeconds(60));
            });
            start.countDown();
            Set<UUID> idsA = new HashSet<>(a.get().stream().map(Job::id).toList());
            Set<UUID> idsB = new HashSet<>(b.get().stream().map(Job::id).toList());

            assertThat(idsA).doesNotContainAnyElementsOf(idsB);
            Set<UUID> all = new HashSet<>(idsA);
            all.addAll(idsB);
            assertThat(all).containsExactlyInAnyOrderElementsOf(due);
        } finally {
            pool.shutdownNow();
        }
    }
}
