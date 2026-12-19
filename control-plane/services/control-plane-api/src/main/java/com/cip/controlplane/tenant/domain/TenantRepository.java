package com.cip.controlplane.tenant.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Store of tenants in {@code control.tenants}. */
public interface TenantRepository {

    /**
     * Inserts a new tenant with its derived names.
     *
     * @throws SlugTakenException if the slug or a derived name is already used
     */
    void insert(Tenant tenant);

    Optional<Tenant> findById(UUID id);

    Optional<Tenant> findBySlug(Slug slug);

    /**
     * Locks the tenant for a status change: a transaction-scoped advisory lock on the tenant id (constitution 3.3),
     * then the row itself. Must run inside a transaction.
     */
    Optional<Tenant> lockForUpdate(UUID id);

    /** Saves the tenant's status after a transition. */
    void updateStatus(Tenant tenant);

    /** One page of the search, in creation order. */
    List<Tenant> search(TenantSearch search);
}
