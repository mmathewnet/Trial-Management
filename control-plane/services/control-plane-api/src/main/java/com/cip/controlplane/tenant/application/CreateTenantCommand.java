package com.cip.controlplane.tenant.application;

/** Input for creating a tenant (FR-001-1, plan section 9). */
public record CreateTenantCommand(String slug, String displayName, String planCode, String firstAdminEmail) {

    @Override
    public String toString() {
        // No email: personal data never goes to logs (plan section 10).
        return "CreateTenantCommand[slug=" + slug + ", planCode=" + planCode + "]";
    }
}
