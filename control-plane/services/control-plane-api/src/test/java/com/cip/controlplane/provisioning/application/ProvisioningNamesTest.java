package com.cip.controlplane.provisioning.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.cip.controlplane.tenant.application.DirectoryEntry;

/**
 * Names are re-validated before any DDL (constitution 1.4). The database's own constraints (T05 of spec 001) make an
 * invalid stored name unreachable, so the check is tested here directly.
 *
 * <p>Spec 002, task T05: TS-002-34.
 */
class ProvisioningNamesTest {

    @ParameterizedTest(name = "TS-002-34 schema \"{0}\", role \"{1}\" is refused")
    @CsvSource({
            "'tenant_x; DROP SCHEMA control', tenant_x_rw",
            "Tenant_Upper,                    Tenant_Upper_rw",
            "tenant_acme,                     tenant_other_rw",
            "tenant_acme,                     'tenant_acme_rw\"; --'"})
    @DisplayName("TS-002-34 invalid or mismatched names fail step validate before any SQL")
    void invalidNamesRefused(String schema, String role) {
        DirectoryEntry entry = new DirectoryEntry(UUID.randomUUID(), "x", "REQUESTED", schema, role, "t-x");

        assertThatThrownBy(() -> ProvisioningJob.checkNames(entry)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest(name = "002-T05 schema \"{0}\" is accepted")
    @CsvSource({"tenant_acme_labs, tenant_acme_labs_rw"})
    @DisplayName("002-T05 valid names pass")
    void validNames(String schema, String role) {
        DirectoryEntry entry = new DirectoryEntry(UUID.randomUUID(), "acme-labs", "REQUESTED", schema, role, "t-acme-labs");

        assertThatCode(() -> ProvisioningJob.checkNames(entry)).doesNotThrowAnyException();
    }
}
