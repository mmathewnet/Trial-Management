package com.cip.controlplane.provisioning.infrastructure;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.cip.tenantschema.TenantChangelog;

/** Provisioning database and tenant changelog (plan 002 D3, D5). */
@Configuration
@EnableConfigurationProperties(ProvisioningProperties.class)
class ProvisioningConfig {

    @Bean
    ProvisioningDatabase provisioningDatabase(ProvisioningProperties properties) {
        return new ProvisioningDatabase(properties);
    }

    @Bean
    TenantChangelog tenantChangelog(ProvisioningProperties properties) {
        return new TenantChangelog(properties.changelog());
    }
}
