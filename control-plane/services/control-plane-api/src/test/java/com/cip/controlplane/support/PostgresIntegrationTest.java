package com.cip.controlplane.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for Spring tests that need the database. The service connects as {@code cp_app}, exactly as in
 * production (ADR-013), never as a superuser; Liquibase runs as {@code cp_migrator}.
 *
 * <p>Spec 001, task T02.
 */
public abstract class PostgresIntegrationTest {

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::jdbcUrl);
        registry.add("spring.datasource.username", () -> "cp_app");
        registry.add("spring.datasource.password", () -> PostgresTestDatabase.password("cp_app"));
        // Liquibase runs at start-up as the schema owner, never as cp_app (plan section 5).
        registry.add("spring.liquibase.user", () -> "cp_migrator");
        registry.add("spring.liquibase.password", () -> PostgresTestDatabase.password("cp_migrator"));
        // Provisioning DDL runs as cp_provisioner (plan 002 D5).
        registry.add("cp.provisioning.username", () -> "cp_provisioner");
        registry.add("cp.provisioning.password", () -> PostgresTestDatabase.password("cp_provisioner"));
    }
}
