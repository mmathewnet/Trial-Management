package com.cip.controlplane.identity.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** {@code control.tenant_identity} (plan 003 section 4). */
public interface TenantIdentityRepository {

    record TenantIdentity(UUID tenantId, int templateVersion, UUID firstAdminUserId, Instant inviteSentAt) {
    }

    Optional<TenantIdentity> find(UUID tenantId);

    void upsert(UUID tenantId, int templateVersion, UUID firstAdminUserId, Instant now);

    void markInviteSent(UUID tenantId, Instant at);
}
