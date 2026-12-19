package com.cip.controlplane.support;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Test class path only: lets the error probes of {@link ErrorProbeController} ({@code /test-only/**}) be called
 * without a token, so error handling can be tested on its own, and the OpenAPI document be fetched (TS-001-62).
 * Production has no such chain, and its document endpoint is off.
 */
@Configuration
public class TestOnlySecurityConfig {

    @Bean
    @Order(0)
    SecurityFilterChain testOnlyProbes(HttpSecurity http) throws Exception {
        return http.securityMatcher("/test-only/**", "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml")
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .build();
    }
}
