package com.cip.controlplane.architecture.fixtures.bad;

import com.cip.controlplane.tenant.domain.Slug;

/** Bad on purpose: reaches into another module's domain package. Used only to prove TS-001-52 catches it. */
public final class UsesTenantDomainFromOutside {

    public String schemaFor(String slug) {
        return Slug.of(slug).schemaName();
    }
}
