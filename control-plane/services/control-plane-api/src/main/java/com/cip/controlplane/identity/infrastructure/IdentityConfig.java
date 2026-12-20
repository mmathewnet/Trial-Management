package com.cip.controlplane.identity.infrastructure;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@link IdentityProperties}. */
@Configuration
@EnableConfigurationProperties(IdentityProperties.class)
class IdentityConfig {
}
