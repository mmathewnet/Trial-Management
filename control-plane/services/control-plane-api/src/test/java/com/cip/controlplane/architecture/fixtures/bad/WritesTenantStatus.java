package com.cip.controlplane.architecture.fixtures.bad;

import com.cip.controlplane.tenant.domain.TenantStatus;

/** Bad on purpose: writes a tenant status outside the domain. Used only to prove TS-001-54 catches it. */
public final class WritesTenantStatus {

    private TenantStatus status = TenantStatus.REQUESTED;

    public void forceActive() {
        status = TenantStatus.ACTIVE;
    }

    public TenantStatus status() {
        return status;
    }
}
