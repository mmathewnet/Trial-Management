package com.cip.controlplane.directory.client;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * The data plane learns tenant status only through the directory API (ADR-001, ADR-010): the library it uses has
 * no way to reach a database or the control-plane service internals.
 *
 * <p>Spec 001, task T14: supports TS-001-43. Spec 003, task T07: TS-003-52 (still no database access, no Spring).
 */
@AnalyzeClasses(packages = "com.cip.controlplane.directory.client", importOptions = ImportOption.DoNotIncludeTests.class)
class LibraryArchitectureTest {

    @ArchTest
    static final ArchRule TS_001_43_no_database_access = noClasses()
            .should().dependOnClassesThat().resideInAnyPackage("java.sql..", "javax.sql..", "org.postgresql..",
                    "org.springframework.jdbc..")
            .as("TS-001-43 the directory client has no database access");

    @ArchTest
    static final ArchRule TS_001_43_no_control_plane_internals = noClasses()
            .should().dependOnClassesThat().resideInAnyPackage("com.cip.controlplane.tenant..",
                    "com.cip.controlplane.shared..", "com.cip.controlplane.directory.api..")
            .as("TS-001-43 the directory client uses no control-plane service class");

    @ArchTest
    static final ArchRule TS_003_52_no_spring = noClasses()
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..")
            .as("TS-003-52 the directory client has no Spring dependency");
}
