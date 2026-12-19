package com.cip.controlplane.architecture.fixtures.bad;

import java.time.Instant;
import java.util.UUID;

import com.cip.controlplane.tenant.domain.Slug;
import com.cip.controlplane.tenant.domain.Tenant;
import com.cip.controlplane.tenant.domain.TenantStatus;

/** Bad on purpose: rebuilds a tenant in any status, bypassing the lifecycle. Used only to prove TS-001-54 catches it. */
public final class RestoresTenant {

    public Tenant forceActive(UUID id) {
        Instant now = Instant.now();
        return Tenant.restore(id, Slug.of("acme-labs"), "Acme", "growth", "a@b.example",
            TenantStatus.ACTIVE, now, "fixture", now, 0);
    }
}
