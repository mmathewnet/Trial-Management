package com.cip.controlplane.tenant.domain;

import static com.cip.controlplane.tenant.domain.TenantStatus.ACTIVE;
import static com.cip.controlplane.tenant.domain.TenantStatus.FAILED;
import static com.cip.controlplane.tenant.domain.TenantStatus.PROVISIONING;
import static com.cip.controlplane.tenant.domain.TenantStatus.REQUESTED;
import static com.cip.controlplane.tenant.domain.TenantStatus.SUSPENDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TenantTest {

    private static final Instant T0 = Instant.parse("2026-12-19T10:00:00Z");
    private static final Instant T1 = T0.plusSeconds(60);
    private static final String ACTOR = "platform:pa-user";

    private static Tenant newTenant() {
        return Tenant.request(UUID.randomUUID(), Slug.of("acme-labs"), "Acme Labs", "growth",
            "Admin@Acme.Example", ACTOR, T0);
    }

    private static Tenant tenantIn(TenantStatus status) {
        Tenant tenant = newTenant();
        switch (status) {
            case REQUESTED -> { }
            case PROVISIONING -> tenant.transitionTo(PROVISIONING, null, "system", T1);
            case ACTIVE -> {
                tenant.transitionTo(PROVISIONING, null, "system", T1);
                tenant.transitionTo(ACTIVE, null, "system", T1);
            }
            case FAILED -> {
                tenant.transitionTo(PROVISIONING, null, "system", T1);
                tenant.transitionTo(FAILED, "step 4 failed", "system", T1);
            }
            case SUSPENDED -> {
                tenant.transitionTo(PROVISIONING, null, "system", T1);
                tenant.transitionTo(ACTIVE, null, "system", T1);
                tenant.transitionTo(SUSPENDED, "non-payment", ACTOR, T1);
            }
        }
        return tenant;
    }

    @Test
    @DisplayName("TS-001-01 (domain) a requested tenant starts in REQUESTED with derived names")
    void requestCreatesRequestedTenant() {
        Tenant tenant = newTenant();

        assertThat(tenant.status()).isEqualTo(REQUESTED);
        assertThat(tenant.slug().schemaName()).isEqualTo("tenant_acme_labs");
        assertThat(tenant.createdBy()).isEqualTo(ACTOR);
        assertThat(tenant.createdAt()).isEqualTo(T0);
        assertThat(tenant.updatedAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("TS-001-07 (domain) creation produces a NULL -> REQUESTED status change")
    void creationStatusChange() {
        Tenant tenant = newTenant();

        StatusChange change = tenant.creationChange();

        assertThat(change.from()).isNull();
        assertThat(change.to()).isEqualTo(REQUESTED);
        assertThat(change.tenantId()).isEqualTo(tenant.id());
        assertThat(change.actor()).isEqualTo(ACTOR);
        assertThat(change.at()).isEqualTo(T0);
    }

    @Test
    @DisplayName("first admin email is stored lower-cased (plan D2)")
    void emailIsLowerCased() {
        assertThat(newTenant().firstAdminEmail()).isEqualTo("admin@acme.example");
    }

    @Test
    @DisplayName("TS-001-07 (domain) an allowed transition changes status and returns the change")
    void allowedTransition() {
        Tenant tenant = tenantIn(ACTIVE);

        StatusChange change = tenant.transitionTo(SUSPENDED, "security incident", ACTOR, T1);

        assertThat(tenant.status()).isEqualTo(SUSPENDED);
        assertThat(tenant.updatedAt()).isEqualTo(T1);
        assertThat(change.from()).isEqualTo(ACTIVE);
        assertThat(change.to()).isEqualTo(SUSPENDED);
        assertThat(change.reason()).isEqualTo("security incident");
        assertThat(change.actor()).isEqualTo(ACTOR);
        assertThat(change.at()).isEqualTo(T1);
    }

    @Test
    @DisplayName("TS-001-05 (domain) a disallowed transition throws and leaves the tenant unchanged")
    void disallowedTransition() {
        Tenant tenant = tenantIn(REQUESTED);

        assertThatThrownBy(() -> tenant.transitionTo(SUSPENDED, "reason", ACTOR, T1))
            .isInstanceOfSatisfying(InvalidTransitionException.class, e -> {
                assertThat(e.from()).isEqualTo(REQUESTED);
                assertThat(e.to()).isEqualTo(SUSPENDED);
            });
        assertThat(tenant.status()).isEqualTo(REQUESTED);
        assertThat(tenant.updatedAt()).isEqualTo(T0);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("FR-001-3 suspend requires a reason")
    void suspendRequiresReason(String reason) {
        Tenant tenant = tenantIn(ACTIVE);

        assertThatThrownBy(() -> tenant.transitionTo(SUSPENDED, reason, ACTOR, T1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(tenant.status()).isEqualTo(ACTIVE);
    }

    @Test
    @DisplayName("FR-001-3 reactivate requires a reason")
    void reactivateRequiresReason() {
        Tenant tenant = tenantIn(SUSPENDED);

        assertThatThrownBy(() -> tenant.transitionTo(ACTIVE, null, ACTOR, T1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(tenant.status()).isEqualTo(SUSPENDED);
    }

    @Test
    @DisplayName("a reason longer than 500 characters is refused")
    void reasonTooLong() {
        Tenant tenant = tenantIn(ACTIVE);

        assertThatThrownBy(() -> tenant.transitionTo(SUSPENDED, "x".repeat(501), ACTOR, T1))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("provisioning transitions do not need a reason")
    void provisioningNeedsNoReason() {
        Tenant tenant = tenantIn(PROVISIONING);

        tenant.transitionTo(ACTIVE, null, "system", T1);

        assertThat(tenant.status()).isEqualTo(ACTIVE);
    }

    @Test
    @DisplayName("invariants: display name, plan code and email are required and bounded")
    void creationInvariants() {
        UUID id = UUID.randomUUID();
        Slug slug = Slug.of("acme-labs");

        assertThatThrownBy(() -> Tenant.request(id, slug, " ", "growth", "a@b.example", ACTOR, T0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Tenant.request(id, slug, "x".repeat(201), "growth", "a@b.example", ACTOR, T0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Tenant.request(id, slug, "Acme", "", "a@b.example", ACTOR, T0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Tenant.request(id, slug, "Acme", "growth", "not-an-email", ACTOR, T0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Tenant.request(id, slug, "Acme", "growth", "a@b.example", " ", T0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Tenant.request(null, slug, "Acme", "growth", "a@b.example", ACTOR, T0))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("restore rebuilds a stored tenant without recording a change")
    void restore() {
        UUID id = UUID.randomUUID();

        Tenant tenant = Tenant.restore(id, Slug.of("acme-labs"), "Acme Labs", "growth", "admin@acme.example",
            SUSPENDED, T0, ACTOR, T1, 3);

        assertThat(tenant.id()).isEqualTo(id);
        assertThat(tenant.status()).isEqualTo(SUSPENDED);
        assertThat(tenant.version()).isEqualTo(3);
        assertThat(tenant.updatedAt()).isEqualTo(T1);
    }

    @Test
    @DisplayName("T12 (domain) a transition from an expected status succeeds")
    void transitionFromExpectedStatus() {
        Tenant tenant = tenantIn(SUSPENDED);

        StatusChange change = tenant.transitionFrom(SUSPENDED, ACTIVE, "paid", ACTOR, T1);

        assertThat(change.from()).isEqualTo(SUSPENDED);
        assertThat(tenant.status()).isEqualTo(ACTIVE);
    }

    @Test
    @DisplayName("T12 (domain) reactivating a PROVISIONING tenant is refused although PROVISIONING -> ACTIVE is legal")
    void transitionFromUnexpectedStatus() {
        Tenant tenant = tenantIn(PROVISIONING);

        assertThatThrownBy(() -> tenant.transitionFrom(SUSPENDED, ACTIVE, "paid", ACTOR, T1))
            .isInstanceOf(InvalidTransitionException.class)
            .satisfies(e -> {
                assertThat(((InvalidTransitionException) e).from()).isEqualTo(PROVISIONING);
                assertThat(((InvalidTransitionException) e).to()).isEqualTo(ACTIVE);
            });
        assertThat(tenant.status()).isEqualTo(PROVISIONING);
    }
}
