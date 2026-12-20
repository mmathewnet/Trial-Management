package com.cip.controlplane.shared.security;

/**
 * Whether a tenant realm's tokens may authenticate (spec 003 FR-003-4, plan D7): only if its tenant exists and is
 * {@code ACTIVE} or {@code SUSPENDED}. Declared here, implemented by the tenant module, so {@code shared} does not
 * depend on {@code tenant} (TS-003-51).
 */
public interface TenantRealmTrust {

    boolean isTrusted(String realm);
}
