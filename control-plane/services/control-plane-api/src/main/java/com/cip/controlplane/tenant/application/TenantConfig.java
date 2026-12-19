package com.cip.controlplane.tenant.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@link TenantProperties}. */
@Configuration
@EnableConfigurationProperties(TenantProperties.class)
class TenantConfig {
}
