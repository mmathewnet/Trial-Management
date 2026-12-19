package com.cip.tenantschema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tenant versions (plan 002 D4).
 *
 * <p>Spec 002, task T02.
 */
class TenantChangelogTest {

    @Test
    @DisplayName("002-T02 the production changelog's latest version is 1")
    void latestVersion() {
        TenantChangelog changelog = TenantChangelog.defaultChangelog();

        assertThat(changelog.latestVersion()).isEqualTo(1);
        assertThat(changelog.contains(1)).isTrue();
        assertThat(changelog.contains(2)).isFalse();
        assertThat(changelog.contains(0)).isFalse();
    }

    @Test
    @DisplayName("002-T02 a changelog with versions 1 and 2 reports 2")
    void twoVersions() {
        assertThat(new TenantChangelog("lint-samples/master-two-versions.yaml").latestVersion()).isEqualTo(2);
    }

    @Test
    @DisplayName("002-T02 a gap in the versions is refused")
    void gapRefused() {
        assertThatThrownBy(() -> new TenantChangelog("lint-samples/master-gap.yaml"))
                .hasMessageContaining("without gaps");
    }

    @Test
    @DisplayName("002-T02 tags are v<N>")
    void tags() {
        assertThat(TenantChangelog.tag(1)).isEqualTo("v1");
        assertThat(TenantChangelog.tag(12)).isEqualTo("v12");
        assertThatThrownBy(() -> TenantChangelog.tag(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
