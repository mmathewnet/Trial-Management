package com.cip.controlplane.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Proves the architecture rules are not vacuous: each one fails on a deliberately bad fixture class.
 * Fixtures live under {@code architecture.fixtures} in test code, so production analysis never sees them.
 */
class ArchitectureRulesDetectViolationsTest {

    private static final JavaClasses FIXTURES =
        // com.cip.archfixtures holds fixtures that must stay outside component scanning (controllers).
        new ClassFileImporter().importPackages("com.cip.controlplane.architecture.fixtures", "com.cip.archfixtures");

    @Test
    @DisplayName("TS-001-50 rule flags a domain class that uses Spring")
    void domainRuleFlagsSpringUse() {
        assertViolated(ArchitectureRules.DOMAIN_IS_FRAMEWORK_FREE, "DomainClassUsingSpring");
    }

    @Test
    @DisplayName("TS-001-52 rule flags a class outside the tenant module that uses tenant.domain")
    void moduleRuleFlagsDomainUseFromOutside() {
        assertViolated(ArchitectureRules.MODULES_MEET_ONLY_THROUGH_APPLICATION, "UsesTenantDomainFromOutside");
    }

    @Test
    @DisplayName("TS-001-53 rule flags a controller method without @RequiresPermission")
    void permissionRuleFlagsUnannotatedEndpoint() {
        assertViolated(ArchitectureRules.ENDPOINTS_DECLARE_PERMISSION, "ControllerWithoutPermission");
    }

    @Test
    @DisplayName("TS-002-50 rule flags a class outside provisioning.infrastructure that uses ProvisioningDatabase")
    void ddlRuleFlagsOutsideUse() {
        assertViolated(ArchitectureRules.ONLY_PROVISIONING_INFRASTRUCTURE_RUNS_DDL, "UsesProvisioningDatabase");
    }

    @Test
    @DisplayName("TS-001-54 rule flags a class outside tenant.domain that writes a TenantStatus field")
    void statusRuleFlagsWriteFromOutside() {
        assertViolated(ArchitectureRules.ONLY_DOMAIN_WRITES_STATUS, "WritesTenantStatus");
    }

    @Test
    @DisplayName("TS-001-54 rule flags a class outside tenant.infrastructure that calls Tenant.restore")
    void restoreRuleFlagsCallFromOutside() {
        assertViolated(ArchitectureRules.ONLY_REPOSITORIES_RESTORE_TENANTS, "RestoresTenant");
    }

    private static void assertViolated(ArchRule rule, String offendingClass) {
        var result = rule.evaluate(FIXTURES);

        assertThat(result.hasViolation()).as("rule should be violated").isTrue();
        assertThat(result.getFailureReport().getDetails()).anyMatch(line -> line.contains(offendingClass));
    }
}
