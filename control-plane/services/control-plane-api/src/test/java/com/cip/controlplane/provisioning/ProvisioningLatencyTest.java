package com.cip.controlplane.provisioning;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * AC-002-1 latency: tenants created at 1 per second become ACTIVE in under 2 minutes at p95. Tag {@code performance}:
 * run with {@code ./gradlew performanceTest}, not in the normal build. 10 tenants (decided 19 Dec 2026, memory).
 *
 * <p>Spec 002, task T10: TS-002-60.
 */
@Tag("performance")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = "cp.jobs.worker-enabled=true")
class ProvisioningLatencyTest extends KeycloakIntegrationTest {

    private static final Logger LOG = LoggerFactory.getLogger(ProvisioningLatencyTest.class);
    private static final int TENANTS = 10;
    private static final Duration LIMIT = Duration.ofMinutes(2);

    @Autowired
    private TenantService tenantService;

    @BeforeEach
    void clean() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @AfterEach
    void dropTenants() {
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @Test
    @DisplayName("TS-002-60 10 tenants created at 1 per second: p95 from create to ACTIVE under 2 minutes")
    void provisioningLatency() throws InterruptedException {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < TENANTS; i++) {
            ids.add(tenantService.create(new CreateTenantCommand("lat-" + (char) ('a' + i) + "x", "Latency", "growth",
                    "l@example.test")).tenantId());
            Thread.sleep(1000);
        }
        Instant deadline = Instant.now().plus(LIMIT).plusSeconds(30);
        while (TestDb.count("control.tenants WHERE status = 'ACTIVE'") < TENANTS && Instant.now().isBefore(deadline)) {
            Thread.sleep(250);
        }

        List<Duration> latencies = new ArrayList<>();
        for (UUID id : ids) {
            Timestamp created = (Timestamp) TestDb.value("SELECT created_at FROM control.tenants WHERE id = '" + id + "'");
            Timestamp active = (Timestamp) TestDb.value("SELECT at FROM control.tenant_status_history WHERE tenant_id = '"
                    + id + "' AND to_status = 'ACTIVE'");
            assertThat(active).as("tenant %s became ACTIVE", id).isNotNull();
            latencies.add(Duration.between(created.toInstant(), active.toInstant()));
        }
        Collections.sort(latencies);
        Duration p95 = latencies.get((int) Math.ceil(latencies.size() * 0.95) - 1);
        LOG.info("TS-002-60 create to ACTIVE over {} tenants: p50 {} ms, p95 {} ms, max {} ms", latencies.size(),
                latencies.get(latencies.size() / 2).toMillis(), p95.toMillis(), latencies.get(latencies.size() - 1).toMillis());
        assertThat(p95).isLessThan(LIMIT);
    }
}
