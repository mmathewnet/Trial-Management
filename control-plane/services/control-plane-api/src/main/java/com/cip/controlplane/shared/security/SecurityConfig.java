package com.cip.controlplane.shared.security;

import java.util.function.Supplier;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import jakarta.servlet.DispatcherType;

/**
 * Authentication for the control-plane API (plan section 10, constitution 2.4). Stateless bearer tokens only; every
 * request needs a valid token except the health check. The Platform API and the internal directory accept only
 * {@code platform}-realm tokens: a valid token from a tenant realm gets 403 (spec 004 FR-004-3, TS-001-32).
 */
@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, KeycloakAuthenticationManagers managers,
            KeycloakIssuers issuers, SecurityProblemHandlers problems) throws Exception {
        AuthorizationManager<RequestAuthorizationContext> platformRealmOnly =
                (authentication, context) -> new AuthorizationDecision(isPlatformToken(authentication, issuers));

        http.csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        // The error page renders errors of requests that were already authorized.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/api/v1/tenants", "/api/v1/tenants/**", "/api/v1/jobs/**",
                                "/api/v1/migrations/**", "/internal/**")
                        .access(platformRealmOnly)
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationManagerResolver(new JwtIssuerAuthenticationManagerResolver(managers))
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .exceptionHandling(e -> e.authenticationEntryPoint(problems).accessDeniedHandler(problems));
        return http.build();
    }

    private static boolean isPlatformToken(Supplier<? extends Authentication> authentication, KeycloakIssuers issuers) {
        return authentication.get() instanceof JwtAuthenticationToken token
                && issuers.isPlatformRealm(token.getToken().getClaimAsString("iss"));
    }
}
