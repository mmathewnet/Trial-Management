package com.cip.controlplane.identity.application;

import java.time.Instant;

/**
 * A tenant's identity as operators see it (plan 003 D12).
 *
 * @param templateVersion realm template version, or {@code null} if identity was never set up
 * @param realmStatus     {@code PRESENT} or {@code MISSING}
 * @param firstAdminSetUp whether the first admin has set a password (the invite was used)
 */
public record IdentityStatus(Integer templateVersion, String realmStatus, Instant inviteSentAt, boolean firstAdminSetUp) {
}
