package com.cip.controlplane.tenant.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * The v1 tenant lifecycle (FR-001-3, ADR-003 section 8). The transition table below is the only
 * place allowed transitions are defined.
 */
public enum TenantStatus {
    REQUESTED,
    PROVISIONING,
    ACTIVE,
    SUSPENDED,
    FAILED;

    /** States this state may move to. */
    public Set<TenantStatus> allowedTargets() {
        return switch (this) {
            case REQUESTED -> EnumSet.of(PROVISIONING);
            case PROVISIONING -> EnumSet.of(ACTIVE, FAILED);
            case FAILED -> EnumSet.of(PROVISIONING);
            case ACTIVE -> EnumSet.of(SUSPENDED);
            case SUSPENDED -> EnumSet.of(ACTIVE);
        };
    }

    public boolean canTransitionTo(TenantStatus target) {
        return allowedTargets().contains(target);
    }
}
