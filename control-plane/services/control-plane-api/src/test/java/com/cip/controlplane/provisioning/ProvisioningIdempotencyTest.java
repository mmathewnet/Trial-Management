package com.cip.controlplane.provisioning;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.job.application.JobContext;
import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.provisioning.application.ProvisioningJob;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TenantSchemaSnapshot;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Each provisioning step run twice gives the same result as once (AC-002-3). The worker is off; steps are run
 * directly, in order. Uses the test changelog with version 2 and a reference-data changeset.
 *
 * <p>Spec 002, task T05: TS-002-03, TS-002-15.
 */
@Tag("acceptance")
@SpringBootTest(properties = "cp.provisioning.changelog=db/changelog/tenant-test/db.changelog-tenant.yaml")
class ProvisioningIdempotencyTest extends KeycloakIntegrationTest {

    @Autowired
    private ProvisioningJob job;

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
    @DisplayName("TS-002-03 every step run a second time leaves the schema and control rows unchanged")
    void everyStepIsIdempotent() {
        UUID id = tenantService.create(new CreateTenantCommand("idem-labs", "Idem", "growth", "i@example.test")).tenantId();
        UUID jobId = (UUID) TestDb.value("SELECT id FROM control.jobs WHERE tenant_id = '" + id + "'");
        JobContext context = new JobContext(jobId, "PROVISION", id, Map.of(), 1);

        for (StepHandler step : job.steps()) {
            step.run(context);
            Map<String, Object> once = TenantSchemaSnapshot.of(id, "tenant_idem_labs", "tenant_idem_labs_rw");
            step.run(context);
            Map<String, Object> twice = TenantSchemaSnapshot.of(id, "tenant_idem_labs", "tenant_idem_labs_rw");
            assertThat(twice).as("after running step %s twice", step.name()).isEqualTo(once);
        }
        assertThat(TestDb.value("SELECT status FROM control.tenants WHERE id = '" + id + "'")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("TS-002-15 a new tenant is provisioned straight to the latest version (2) with its reference data")
    void latestVersion() {
        UUID id = tenantService.create(new CreateTenantCommand("latest-labs", "Latest", "growth", "l@example.test")).tenantId();
        UUID jobId = (UUID) TestDb.value("SELECT id FROM control.jobs WHERE tenant_id = '" + id + "'");
        JobContext context = new JobContext(jobId, "PROVISION", id, Map.of(), 1);

        job.steps().forEach(step -> step.run(context));

        assertThat(TestDb.rows("SELECT version, status FROM control.tenant_schema_versions WHERE tenant_id = '" + id + "'"))
                .containsExactly(Map.of("version", 2, "status", "CURRENT"));
        assertThat(TestDb.value("SELECT note FROM tenant_latest_labs.tenant_schema_info")).isEqualTo("reference");
        assertThat(TestDb.count("tenant_latest_labs.databasechangelog WHERE tag = 'v2'")).isEqualTo(1);
    }
}
