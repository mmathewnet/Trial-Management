package com.cip.controlplane.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cip.controlplane.migration.domain.PauseRule;

/**
 * The pause rule and wave limits (FR-002-7, plan 002 D11).
 *
 * <p>Spec 002, task T07: TS-002-29.
 */
class PauseRuleTest {

    @Test
    @DisplayName("TS-002-29 5 % failures does not pause; more than 5 % does, if batches remain")
    void threshold() {
        assertThat(PauseRule.shouldPause(1, 2, 40, 0.05, false)).as("2 of 40 = 5 %").isFalse();
        assertThat(PauseRule.shouldPause(1, 3, 40, 0.05, false)).as("3 of 40 = 7.5 %").isTrue();
        assertThat(PauseRule.shouldPause(1, 0, 40, 0.05, false)).isFalse();
    }

    @Test
    @DisplayName("TS-002-29 a failed canary always pauses")
    void canary() {
        assertThat(PauseRule.shouldPause(0, 1, 1, 0.05, false)).isTrue();
        assertThat(PauseRule.shouldPause(0, 0, 1, 0.05, false)).isFalse();
    }

    @Test
    @DisplayName("TS-002-29 failures in the last batch complete the wave instead of pausing it")
    void lastBatch() {
        assertThat(PauseRule.shouldPause(3, 1, 3, 0.05, true)).isFalse();
    }

    @Test
    @DisplayName("TS-002-29 batchSize 1-500 and parallelism 1-5 are enforced")
    void limits() {
        assertThatCode(() -> PauseRule.checkLimits(1, 1)).doesNotThrowAnyException();
        assertThatCode(() -> PauseRule.checkLimits(500, 5)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PauseRule.checkLimits(0, 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PauseRule.checkLimits(501, 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PauseRule.checkLimits(50, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PauseRule.checkLimits(50, 6)).isInstanceOf(IllegalArgumentException.class);
    }
}
