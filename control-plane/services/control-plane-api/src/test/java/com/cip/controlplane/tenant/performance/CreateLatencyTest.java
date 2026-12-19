package com.cip.controlplane.tenant.performance;

import static com.cip.controlplane.support.TestApi.TENANTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;

/**
 * AC-001-1 latency: 200 create requests at 10 per second, p95 under 500 ms. Tagged {@code performance}: excluded
 * from the normal build and run with {@code ./gradlew performanceTest} (plan section 14: timing on shared machines
 * is unreliable). Intended to run nightly on a staging-like environment once CI exists.
 *
 * <p>Spec 001, task T17: TS-001-60.
 */
@Tag("performance")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CreateLatencyTest extends KeycloakIntegrationTest {

    private static final Logger LOG = LoggerFactory.getLogger(CreateLatencyTest.class);
    private static final int WARM_UP = 10;
    private static final int REQUESTS = 200;
    private static final long INTERVAL_MS = 100; // 10 per second
    private static final long P95_LIMIT_MS = 500;

    @Value("${local.server.port}")
    private int port;

    @Test
    @DisplayName("TS-001-60 200 creates at 10 per second have a p95 latency under 500 ms")
    void createLatency() throws Exception {
        PostgresTestDatabase.truncateControlTables();
        String token = KeycloakTestServer.clientToken("crm-writer");
        try (TestApi api = new TestApi(port)) {
            for (int i = 0; i < WARM_UP; i++) {
                assertThat(create(api, token, "warm" + i).statusCode()).isEqualTo(202);
            }

            ScheduledExecutorService pacer = Executors.newSingleThreadScheduledExecutor();
            ExecutorService senders = Executors.newFixedThreadPool(20);
            List<Future<Long>> results = Collections.synchronizedList(new ArrayList<>());
            try {
                for (int i = 0; i < REQUESTS; i++) {
                    int n = i;
                    pacer.schedule(() -> results.add(senders.submit(() -> {
                        long start = System.nanoTime();
                        HttpResponse<String> response = create(api, token, "perf" + n);
                        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
                        return millis;
                    })), n * INTERVAL_MS, TimeUnit.MILLISECONDS);
                }
                pacer.shutdown();
                assertThat(pacer.awaitTermination(REQUESTS * INTERVAL_MS + 10_000, TimeUnit.MILLISECONDS)).isTrue();

                List<Long> latencies = new ArrayList<>();
                for (Future<Long> result : List.copyOf(results)) {
                    latencies.add(result.get(30, TimeUnit.SECONDS));
                }
                Collections.sort(latencies);
                long p50 = latencies.get(latencies.size() / 2);
                long p95 = latencies.get((int) Math.ceil(latencies.size() * 0.95) - 1);
                long max = latencies.get(latencies.size() - 1);
                LOG.info("TS-001-60 create latency over {} requests: p50 {} ms, p95 {} ms, max {} ms",
                        latencies.size(), p50, p95, max);

                assertThat(latencies).hasSize(REQUESTS);
                assertThat(p95).as("p95 create latency in ms").isLessThan(P95_LIMIT_MS);
            } finally {
                senders.shutdownNow();
                pacer.shutdownNow();
            }
        }
    }

    private static HttpResponse<String> create(TestApi api, String token, String suffix) {
        return api.post(TENANTS, token, Map.of("slug", "lat-" + suffix, "displayName", "Latency " + suffix,
                "planCode", "growth", "firstAdminEmail", "perf@example.test"));
    }
}
