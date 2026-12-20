package com.cip.controlplane.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import java.util.List;

import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.shared.security.RequiresPermission;

import com.cip.controlplane.tenant.domain.Tenant;
import com.cip.controlplane.tenant.domain.TenantStatus;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;

/**
 * Module and layer rules for the control plane (ADR-008, root CLAUDE.md §4.2 and §5.3).
 * Rules on packages that do not exist yet allow an empty match, so they start to apply as soon as
 * later tasks add those packages.
 */
public final class ArchitectureRules {

    static final String BASE = "com.cip.controlplane.";

    /** Business modules of plan section 3. {@code shared} is cross-cutting and open to all modules. */
    static final List<String> MODULES = List.of("tenant", "job", "audit", "identity", "directory", "provisioning", "migration");

    private ArchitectureRules() {
    }

    /** TS-001-50: the domain layer depends on no framework, persistence, API or application code. */
    public static final ArchRule DOMAIN_IS_FRAMEWORK_FREE = noClasses()
        .that().resideInAPackage("..domain..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "org.springframework..", "java.sql..", "javax.sql..", "jakarta..",
            "..infrastructure..", "..api..", "..application..")
        .as("TS-001-50 domain classes depend on no Spring, JDBC, Jakarta, infrastructure, API or application class");

    /** TS-001-51: controllers go through application services, never to repositories or other infrastructure. */
    public static final ArchRule API_DOES_NOT_USE_INFRASTRUCTURE = noClasses()
        .that().resideInAPackage("..api..")
        .should().dependOnClassesThat().resideInAPackage("..infrastructure..")
        .allowEmptyShould(true)
        .as("TS-001-51 API classes do not use infrastructure classes");

    /** TS-001-52: a module uses another module only through that module's application package. */
    public static final ArchRule MODULES_MEET_ONLY_THROUGH_APPLICATION = CompositeArchRule.of(
            MODULES.stream().map(ArchitectureRules::onlyApplicationPackageIsPublic).toList())
        .as("TS-001-52 modules use each other only through their application packages");

    /** Supports TS-001-52: no dependency cycles between modules. */
    public static final ArchRule NO_CYCLES_BETWEEN_MODULES = slices()
        .matching(BASE + "(*)..")
        .should().beFreeOfCycles()
        .allowEmptyShould(true)
        .as("TS-001-52 no dependency cycles between modules");

    /** TS-001-54: only the tenant domain writes a tenant status. */
    public static final ArchRule ONLY_DOMAIN_WRITES_STATUS = noClasses()
        .that().resideOutsideOfPackage(BASE + "tenant.domain..")
        .should().setFieldWhere(fieldOfType(TenantStatus.class))
        .as("TS-001-54 no class outside tenant.domain writes a TenantStatus field");

    /** TS-001-54: only repositories rebuild a stored tenant; everyone else changes status through transitionTo. */
    public static final ArchRule ONLY_REPOSITORIES_RESTORE_TENANTS = noClasses()
        .that().resideOutsideOfPackages(BASE + "tenant.domain..", BASE + "tenant.infrastructure..")
        .should().callMethodWhere(callTo(Tenant.class, "restore"))
        .as("TS-001-54 only tenant.infrastructure calls Tenant.restore");

    /** TS-001-53: every endpoint declares its permission (preview of spec 004 AC-004-5). */
    public static final ArchRule ENDPOINTS_DECLARE_PERMISSION = methods()
        .that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
        .and().areDeclaredInClassesThat().areNotAssignableTo(ErrorController.class)
        .and().areMetaAnnotatedWith(RequestMapping.class)
        .should().beAnnotatedWith(RequiresPermission.class)
        .allowEmptyShould(true)
        .as("TS-001-53 every controller endpoint is annotated with @RequiresPermission");

    /** TS-002-50: only provisioning.infrastructure uses the DDL connection (cp_provisioner). */
    public static final ArchRule ONLY_PROVISIONING_INFRASTRUCTURE_RUNS_DDL = noClasses()
        .that().resideOutsideOfPackage(BASE + "provisioning.infrastructure..")
        .should().dependOnClassesThat().haveFullyQualifiedName(BASE + "provisioning.infrastructure.ProvisioningDatabase")
        .as("TS-002-50 only provisioning.infrastructure uses ProvisioningDatabase");

    /** TS-002-52: step handlers live in the modules that own jobs' work: provisioning or migration. */
    public static final ArchRule STEP_HANDLERS_IN_OWNING_MODULES = classes()
        .that().implement(StepHandler.class).and().areNotInterfaces().and().areNotAnonymousClasses()
        .should().resideInAnyPackage(BASE + "provisioning..", BASE + "migration..")
        .allowEmptyShould(true)
        .as("TS-002-52 step handlers live in provisioning or migration");

    /** TS-002-51: provisioning and migration change a tenant only through tenant.application. */
    public static final ArchRule JOBS_CHANGE_TENANTS_THROUGH_APPLICATION = noClasses()
        .that().resideInAnyPackage(BASE + "provisioning..", BASE + "migration..")
        .should().dependOnClassesThat().resideInAnyPackage(BASE + "tenant.domain..", BASE + "tenant.infrastructure..",
            BASE + "tenant.api..")
        .as("TS-002-51 provisioning and migration use the tenant module only through tenant.application");

    /** TS-003-50: only identity.infrastructure calls the Keycloak Admin API. */
    public static final ArchRule ONLY_IDENTITY_INFRASTRUCTURE_ADMINISTERS_KEYCLOAK = noClasses()
        .that().resideOutsideOfPackage(BASE + "identity.infrastructure..")
        .should().dependOnClassesThat().haveFullyQualifiedName(BASE + "identity.infrastructure.KeycloakAdminClient")
        .as("TS-003-50 only identity.infrastructure uses KeycloakAdminClient");

    /** TS-003-51: token validation in {@code shared} asks about tenant realms through an interface it declares. */
    public static final ArchRule SHARED_DOES_NOT_DEPEND_ON_MODULES = noClasses()
        .that().resideInAPackage(BASE + "shared..")
        .should().dependOnClassesThat().resideInAnyPackage(BASE + "tenant..", BASE + "identity..",
            BASE + "provisioning..", BASE + "migration..", BASE + "job..", BASE + "audit..", BASE + "directory..")
        .as("TS-003-51 shared depends on no business module");

    private static ArchRule onlyApplicationPackageIsPublic(String module) {
        String root = BASE + module;
        return noClasses()
            .that().resideOutsideOfPackage(root + "..")
            .should().dependOnClassesThat().resideInAnyPackage(
                root + ".domain..", root + ".infrastructure..", root + ".api..")
            .allowEmptyShould(true)
            .as("only " + root + ".application is used from outside module " + module);
    }

    private static DescribedPredicate<JavaFieldAccess> fieldOfType(Class<?> type) {
        return DescribedPredicate.describe("a field of type " + type.getSimpleName(),
            access -> access.getTarget().getRawType().isEquivalentTo(type));
    }

    private static DescribedPredicate<JavaMethodCall> callTo(Class<?> owner, String method) {
        return DescribedPredicate.describe(owner.getSimpleName() + "." + method,
            call -> call.getTarget().getOwner().isEquivalentTo(owner) && call.getTarget().getName().equals(method));
    }
}
