package com.cip.controlplane.tenant.application;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Tenant registry settings.
 *
 * @param planCodes plan codes a tenant may be created with; spec 005 replaces this list with the plans table (D3)
 */
@ConfigurationProperties("cp.tenants")
public record TenantProperties(List<String> planCodes) {

    public TenantProperties {
        if (planCodes == null || planCodes.isEmpty()) {
            throw new IllegalArgumentException("cp.tenants.plan-codes must list at least one plan code");
        }
        planCodes = List.copyOf(planCodes);
    }
}
