package com.cip.controlplane.directory.client;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Service access tokens by OAuth2 client credentials (for example client {@code dp-service} in realm
 * {@code platform}). A token is reused until 30 seconds before it expires. The secret is never logged.
 */
public class ClientCredentialsTokens implements Supplier<String> {

    private static final Duration EARLY_REFRESH = Duration.ofSeconds(30);

    private final URI tokenUrl;
    private final String clientId;
    private final String clientSecret;
    private final Clock clock;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    private String token;
    private Instant refreshAt = Instant.MIN;

    public ClientCredentialsTokens(URI tokenUrl, String clientId, String clientSecret) {
        this(tokenUrl, clientId, clientSecret, Clock.systemUTC(), HttpClient.newHttpClient());
    }

    public ClientCredentialsTokens(URI tokenUrl, String clientId, String clientSecret, Clock clock, HttpClient http) {
        this.tokenUrl = tokenUrl;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.clock = clock;
        this.http = http;
    }

    @Override
    public synchronized String get() {
        Instant now = clock.instant();
        if (token == null || !now.isBefore(refreshAt)) {
            JsonNode response = requestToken();
            token = response.get("access_token").asString();
            long expiresIn = response.has("expires_in") ? response.get("expires_in").asLong() : 60;
            refreshAt = now.plusSeconds(expiresIn).minus(EARLY_REFRESH);
        }
        return token;
    }

    private JsonNode requestToken() {
        String form = "grant_type=client_credentials&client_id=" + encode(clientId) + "&client_secret=" + encode(clientSecret);
        HttpRequest request = HttpRequest.newBuilder(tokenUrl)
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Token endpoint answered " + response.statusCode());
            }
            return json.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while requesting a token", e);
        } catch (IOException e) {
            throw new IllegalStateException("Token endpoint unreachable", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
