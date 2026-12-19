package com.cip.controlplane.tenant.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * A page of the tenant search (plan section 6), ordered by creation time then id.
 *
 * @param query          slug prefix or display-name prefix (case-insensitive), or an exact admin email if it
 *                       contains {@code @}; {@code null} for all
 * @param status         only tenants in this status, or {@code null}
 * @param afterCreatedAt with {@code afterId}: return tenants after this position, or {@code null} from the start
 * @param limit          most rows to return
 */
public record TenantSearch(String query, TenantStatus status, Instant afterCreatedAt, UUID afterId, int limit) {

    public boolean isEmailQuery() {
        return query != null && query.indexOf('@') >= 0;
    }
}
