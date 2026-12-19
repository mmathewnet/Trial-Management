package com.cip.controlplane.tenant.api;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/tenants} (plan section 9). The slug format, reserved names and plan codes are
 * checked by the application service. Unknown properties are refused (plan section 10).
 */
public record CreateTenantRequest(
        @NotBlank String slug,
        @NotBlank @Size(max = 200) String displayName,
        @NotBlank @Size(max = 50) String planCode,
        @NotBlank @Email @Size(max = 320) String firstAdminEmail) {

    @Override
    public String toString() {
        return "CreateTenantRequest[slug=" + slug + ", planCode=" + planCode + "]";
    }
}
