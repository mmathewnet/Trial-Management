package com.cip.controlplane.directory.client;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the control-plane tenant directory (ADR-010) for data-plane services.
 *
 * <ul>
 * <li>Each answer, including "unknown tenant", is cached for at most {@link #MAX_CACHE_TTL}, so a suspension
 *     reaches the data plane within 60 seconds (spec 001 FR-001-5).
 * <li>If the directory cannot be reached, the last answer ever received for that tenant is used (last known
 *     good), however old; with no earlier answer, {@link TenantDirectoryUnavailableException} is thrown.
 * <li>Calls use a service token with scope {@code directory:read}; the library has no database access at all.
 * </ul>
 */
public class TenantDirectory {

    /** Longest allowed cache lifetime: the suspension delay accepted by FR-001-5 (TS-001-21). */
    public static final Duration MAX_CACHE_TTL = Duration.ofSeconds(60);
    public static final Duration DEFAULT_CACHE_TTL = MAX_CACHE_TTL;

    private static final Logger LOG = LoggerFactory.getLogger(TenantDirectory.class);
    private static final Pattern SLUG = Pattern.compile("[a-z][a-z0-9-]{2,30}");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);

    private record Cached(Optional<TenantEntry> entry, Instant fetchedAt) {
    }

    private final URI directoryUrl;
    private final Supplier<String> serviceToken;
    private final Duration cacheTtl;
    private final Clock clock;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public TenantDirectory(URI controlPlaneUrl, Supplier<String> serviceToken) {
        this(controlPlaneUrl, serviceToken, DEFAULT_CACHE_TTL, Clock.systemUTC(),
                HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build());
    }

    /**
     * @param cacheTtl how long an answer is trusted; positive and at most {@link #MAX_CACHE_TTL}
     */
    public TenantDirectory(URI controlPlaneUrl, Supplier<String> serviceToken, Duration cacheTtl, Clock clock,
            HttpClient http) {
        if (cacheTtl.isNegative() || cacheTtl.isZero() || cacheTtl.compareTo(MAX_CACHE_TTL) > 0) {
            throw new IllegalArgumentException("Directory cache lifetime must be more than 0 and at most 60 seconds");
        }
        String base = controlPlaneUrl.toString().replaceAll("/+$", "");
        this.directoryUrl = URI.create(base + "/internal/v1/tenant-directory/");
        this.serviceToken = serviceToken;
        this.cacheTtl = cacheTtl;
        this.clock = clock;
        this.http = http;
    }

    public Duration cacheTtl() {
        return cacheTtl;
    }

    /**
     * Age of the oldest cached answer, or zero when the cache is empty. Data-plane services expose it as the gauge
     * {@code cp_directory_cache_age_seconds} (plan section 11); above the cache lifetime it means the directory
     * is unreachable and last known answers are in use.
     */
    public Duration oldestCacheAge() {
        Instant now = clock.instant();
        return cache.values().stream()
                .map(c -> Duration.between(c.fetchedAt(), now))
                .max(Duration::compareTo)
                .orElse(Duration.ZERO);
    }

    /**
     * The tenant with this slug, or empty if there is none.
     *
     * @throws TenantDirectoryUnavailableException if the directory cannot be reached and nothing is known yet
     */
    public Optional<TenantEntry> find(String slug) {
        if (slug == null || !SLUG.matcher(slug).matches()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        Cached cached = cache.get(slug);
        if (cached != null && now.isBefore(cached.fetchedAt().plus(cacheTtl))) {
            return cached.entry();
        }
        try {
            Optional<TenantEntry> fresh = fetch(slug);
            cache.put(slug, new Cached(fresh, now));
            return fresh;
        } catch (IOException | RuntimeException e) {
            if (cached != null) {
                LOG.warn("Tenant directory unreachable; using the last known answer for {}", slug);
                return cached.entry();
            }
            throw new TenantDirectoryUnavailableException("Tenant directory unreachable", e);
        }
    }

    private Optional<TenantEntry> fetch(String slug) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(directoryUrl.resolve(slug))
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + serviceToken.get())
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() != 200) {
            throw new IOException("Tenant directory answered " + response.statusCode());
        }
        JsonNode body = json.readTree(response.body());
        return Optional.of(new TenantEntry(
                UUID.fromString(body.get("tenantId").asString()),
                body.get("slug").asString(),
                body.get("status").asString(),
                body.get("schemaName").asString(),
                body.get("dbRole").asString(),
                body.get("realmName").asString()));
    }
}
