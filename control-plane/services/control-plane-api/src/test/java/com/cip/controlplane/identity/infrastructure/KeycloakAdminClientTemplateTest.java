package com.cip.controlplane.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Spec 003, task T09: TS-003-40 (path templates carry no realm name, id, email or query). */
class KeycloakAdminClientTemplateTest {

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "/admin/realms, /admin/realms",
        "/admin/realms/t-acme-labs, /admin/realms/{realm}",
        "/admin/realms/t-acme-labs/users?exact=true&email=a%40b.example, /admin/realms/{realm}/users",
        "/admin/realms/t-acme-labs/users/0f8c9a2e-1b2c-4d5e-8f90-123456789abc/role-mappings/realm, /admin/realms/{realm}/users/{id}/role-mappings/realm",
        "/admin/realms/t-a/clients/0f8c9a2e-1b2c-4d5e-8f90-123456789abc/default-client-scopes/1f8c9a2e-1b2c-4d5e-8f90-123456789abc, /admin/realms/{realm}/clients/{id}/default-client-scopes/{id}"
    })
    @DisplayName("TS-003-40 path templates for spans, metrics and errors")
    void template(String path, String expected) {
        assertThat(KeycloakAdminClient.template(path)).isEqualTo(expected);
    }
}
