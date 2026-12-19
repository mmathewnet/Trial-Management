package com.cip.controlplane.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for Spring tests that need the database. The service connects as {@code cp_app}, exactly as in
 * production (ADR-013), never as a superuser.
 *
 * <p>Spec 001, task T02.
 */
public abstract class PostgresIntegrationTest {

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::jdbcUrl);
        registry.add("spring.datasource.username", () -> "cp_app");
        registry.add("spring.datasource.password", () -> PostgresTestDatabase.password("cp_app"));
    }
}
