package com.cip.controlplane.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Spec 001, task T03: applies the architecture rules to all production classes on every build.
 * Each field name carries its test-spec id.
 */
@AnalyzeClasses(packages = "com.cip.controlplane", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule TS_001_50_domain_is_framework_free = ArchitectureRules.DOMAIN_IS_FRAMEWORK_FREE;

    @ArchTest
    static final ArchRule TS_001_51_api_does_not_use_infrastructure = ArchitectureRules.API_DOES_NOT_USE_INFRASTRUCTURE;

    @ArchTest
    static final ArchRule TS_001_52_modules_meet_only_through_application =
        ArchitectureRules.MODULES_MEET_ONLY_THROUGH_APPLICATION;

    @ArchTest
    static final ArchRule TS_001_52_no_cycles_between_modules = ArchitectureRules.NO_CYCLES_BETWEEN_MODULES;

    @ArchTest
    static final ArchRule TS_001_53_endpoints_declare_permission = ArchitectureRules.ENDPOINTS_DECLARE_PERMISSION;

    @ArchTest
    static final ArchRule TS_002_50_only_provisioning_runs_ddl = ArchitectureRules.ONLY_PROVISIONING_INFRASTRUCTURE_RUNS_DDL;

    @ArchTest
    static final ArchRule TS_002_51_jobs_change_tenants_through_application =
        ArchitectureRules.JOBS_CHANGE_TENANTS_THROUGH_APPLICATION;

    @ArchTest
    static final ArchRule TS_002_52_step_handlers_in_owning_modules = ArchitectureRules.STEP_HANDLERS_IN_OWNING_MODULES;

    @ArchTest
    static final ArchRule TS_003_50_only_identity_administers_keycloak =
        ArchitectureRules.ONLY_IDENTITY_INFRASTRUCTURE_ADMINISTERS_KEYCLOAK;

    @ArchTest
    static final ArchRule TS_003_51_shared_depends_on_no_module = ArchitectureRules.SHARED_DOES_NOT_DEPEND_ON_MODULES;

    @ArchTest
    static final ArchRule TS_001_54_only_domain_writes_status = ArchitectureRules.ONLY_DOMAIN_WRITES_STATUS;

    @ArchTest
    static final ArchRule TS_001_54_only_repositories_restore_tenants =
        ArchitectureRules.ONLY_REPOSITORIES_RESTORE_TENANTS;
}
