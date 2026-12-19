package com.cip.controlplane.tenant.domain;

import static com.cip.controlplane.tenant.domain.TenantStatus.ACTIVE;
import static com.cip.controlplane.tenant.domain.TenantStatus.FAILED;
import static com.cip.controlplane.tenant.domain.TenantStatus.PROVISIONING;
import static com.cip.controlplane.tenant.domain.TenantStatus.REQUESTED;
import static com.cip.controlplane.tenant.domain.TenantStatus.SUSPENDED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class TenantStatusTest {

    /** FR-001-3: the only allowed transitions. */
    private static final Set<String> ALLOWED = Set.of(
        "REQUESTED->PROVISIONING",
        "PROVISIONING->ACTIVE",
        "PROVISIONING->FAILED",
        "FAILED->PROVISIONING",
        "ACTIVE->SUSPENDED",
        "SUSPENDED->ACTIVE");

    static Stream<Arguments> allPairs() {
        return Stream.of(TenantStatus.values())
            .flatMap(from -> Stream.of(TenantStatus.values()).map(to -> Arguments.of(from, to)));
    }

    @Test
    @DisplayName("TS-001-15 v1 has exactly the five states of FR-001-3")
    void fiveStates() {
        assertThat(TenantStatus.values()).containsExactly(REQUESTED, PROVISIONING, ACTIVE, SUSPENDED, FAILED);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("allPairs")
    @DisplayName("TS-001-15 all 25 pairs: exactly the 6 allowed transitions succeed")
    void transitionTable(TenantStatus from, TenantStatus to) {
        boolean expected = ALLOWED.contains(from + "->" + to);

        assertThat(from.canTransitionTo(to)).isEqualTo(expected);
    }

    @Test
    @DisplayName("TS-001-15 the table allows exactly 6 transitions")
    void sixAllowed() {
        long allowed = allPairs().filter(a -> {
            Object[] pair = a.get();
            return ((TenantStatus) pair[0]).canTransitionTo((TenantStatus) pair[1]);
        }).count();

        assertThat(allowed).isEqualTo(6);
    }
}
