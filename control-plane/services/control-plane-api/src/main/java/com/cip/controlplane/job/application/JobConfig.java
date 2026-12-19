package com.cip.controlplane.job.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@link JobsProperties}. Scheduling is enabled by the idempotency module's configuration. */
@Configuration
@EnableConfigurationProperties(JobsProperties.class)
class JobConfig {
}
