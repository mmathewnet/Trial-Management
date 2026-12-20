package com.cip.controlplane.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cip.controlplane.shared.security.SecurityProperties;
import com.cip.controlplane.tenant.domain.TenantRepository;

/** Spec 003, task T06: TS-003-31 (cache part): trust answers are reused for 60 seconds, then looked up again. */
class TenantRealmTrustServiceTest {

    private static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-12-20T10:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    @DisplayName("TS-003-31 a trust answer is cached for 60 s; malformed realm names are refused without a lookup")
    void cachesSixtySeconds() {
        TenantRepository repository = mock(TenantRepository.class);
        when(repository.findBySlug(any())).thenReturn(Optional.empty());
        MovableClock clock = new MovableClock();
        TenantRealmTrustService trust = new TenantRealmTrustService(repository,
                new SecurityProperties("http://kc", "platform", Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMinutes(10)),
                clock);

        assertThat(trust.isTrusted("t-gone-labs")).isFalse();
        clock.now = clock.now.plusSeconds(59);
        assertThat(trust.isTrusted("t-gone-labs")).isFalse();
        verify(repository, times(1)).findBySlug(any());

        clock.now = clock.now.plusSeconds(2);
        trust.isTrusted("t-gone-labs");
        verify(repository, times(2)).findBySlug(any());

        assertThat(trust.isTrusted("platform")).isFalse();
        assertThat(trust.isTrusted("t-Bad_Slug")).isFalse();
        assertThat(trust.isTrusted("t-")).isFalse();
        verify(repository, times(2)).findBySlug(any());
    }
}
