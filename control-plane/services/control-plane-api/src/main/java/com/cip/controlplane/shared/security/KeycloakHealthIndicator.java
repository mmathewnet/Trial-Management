package com.cip.controlplane.shared.security;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Health of the identity provider (plan section 11): the platform realm must answer. Can be switched off with
 * {@code cp.health.keycloak.enabled=false} (tests without Keycloak).
 */
@Component("keycloak")
@ConditionalOnProperty(name = "cp.health.keycloak.enabled", havingValue = "true", matchIfMissing = true)
public class KeycloakHealthIndicator implements HealthIndicator {

    private final URI realmUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public KeycloakHealthIndicator(SecurityProperties properties) {
        this.realmUrl = URI.create(properties.keycloakUrl() + "/realms/" + properties.platformRealm());
    }

    @Override
    public Health health() {
        try {
            HttpResponse<Void> response = http.send(
                    HttpRequest.newBuilder(realmUrl).timeout(Duration.ofSeconds(3)).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            return response.statusCode() == 200 ? Health.up().build() : Health.down().build();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Health.down().build();
        } catch (java.io.IOException e) {
            return Health.down().build();
        }
    }
}
