package com.cip.controlplane.provisioning;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.PostgresIntegrationTest;

/**
 * Liquibase's own log messages, errors included, name tenant schemas (ADR-009 §4.1), so its logger is off; failures
 * reach the log only through the job runner, redacted (plan 002 D13).
 *
 * <p>Spec 003, task T06: regression for a Liquibase lock-release error that named a schema (TS-002-42).
 */
@SpringBootTest
class LiquibaseLoggingTest extends PostgresIntegrationTest {

    @Test
    @DisplayName("TS-002-42 Liquibase logs nothing, not even errors, because its messages name tenant schemas")
    void liquibaseLoggerIsOff() {
        assertThat(LoggerFactory.getLogger("liquibase.command").isErrorEnabled()).isFalse();
        assertThat(LoggerFactory.getLogger("liquibase.lockservice").isErrorEnabled()).isFalse();
    }
}
