package com.cip.controlplane.identity.application;

import java.util.UUID;

/** A tenant as its realm needs it (plan 003 D3). */
public record TenantRealm(UUID tenantId, String slug, String realm, String displayName) {
}
