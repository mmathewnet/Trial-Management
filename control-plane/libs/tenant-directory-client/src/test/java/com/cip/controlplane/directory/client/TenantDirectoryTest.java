package com.cip.controlplane.directory.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Cache, last-known-good fallback and request rules of the directory client (ADR-010).
 *
 * <p>Spec 001, task T14: TS-001-21 and client behaviour.
 */
class TenantDirectoryTest {

    private static final UUID TENANT = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> status = new AtomicReference<>("ACTIVE");
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-19T10:00:00Z"));

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/tenant-directory/", exchange -> {
            calls.incrementAndGet();
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String slug = exchange.getRequestURI().getPath().substring("/internal/v1/tenant-directory/".length());
            byte[] body;
            int code;
            if (slug.equals("acme-labs")) {
                code = 200;
                body = ("{\"tenantId\":\"" + TENANT + "\",\"slug\":\"acme-labs\",\"status\":\"" + status.get()
                        + "\",\"schemaName\":\"tenant_acme_labs\",\"dbRole\":\"tenant_acme_labs_rw\","
                        + "\"realmName\":\"t-acme-labs\"}").getBytes(StandardCharsets.UTF_8);
            } else {
                code = 404;
                body = "{}".getBytes(StandardCharsets.UTF_8);
            }
            exchange.sendResponseHeaders(code, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("TS-001-21 the default cache lifetime is at most 60 seconds")
    void defaultCacheAtMost60Seconds() {
        assertThat(TenantDirectory.DEFAULT_CACHE_TTL).isLessThanOrEqualTo(Duration.ofSeconds(60));
        assertThat(new TenantDirectory(url(), () -> "t").cacheTtl()).isLessThanOrEqualTo(Duration.ofSeconds(60));
    }

    @Test
    @DisplayName("TS-001-21 a cache lifetime over 60 seconds is refused")
    void cacheOver60SecondsRefused() {
        assertThatThrownBy(() -> directory(Duration.ofSeconds(61))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> directory(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("T14 a found tenant is returned with its status and schema, using the service token")
    void findsTenant() {
        TenantEntry entry = directory(Duration.ofSeconds(60)).find("acme-labs").orElseThrow();

        assertThat(entry.tenantId()).isEqualTo(TENANT);
        assertThat(entry.status()).isEqualTo("ACTIVE");
        assertThat(entry.schemaName()).isEqualTo("tenant_acme_labs");
        assertThat(authorization.get()).isEqualTo("Bearer service-token");
    }

    @Test
    @DisplayName("T14 answers are cached for the cache lifetime, then fetched again")
    void cachesUntilExpiry() {
        TenantDirectory directory = directory(Duration.ofSeconds(60));
        directory.find("acme-labs");
        status.set("SUSPENDED");

        clock.advance(Duration.ofSeconds(59));
        assertThat(directory.find("acme-labs").orElseThrow().status()).isEqualTo("ACTIVE");
        assertThat(calls.get()).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        assertThat(directory.find("acme-labs").orElseThrow().isSuspended()).isTrue();
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("T14 an unknown tenant is empty, and that answer is cached too")
    void unknownTenant() {
        TenantDirectory directory = directory(Duration.ofSeconds(60));

        assertThat(directory.find("nobody")).isEmpty();
        assertThat(directory.find("nobody")).isEmpty();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("T14 a malformed slug is empty without calling the directory")
    void malformedSlug() {
        TenantDirectory directory = directory(Duration.ofSeconds(60));

        assertThat(directory.find("../admin")).isEmpty();
        assertThat(directory.find(null)).isEmpty();
        assertThat(calls.get()).isZero();
    }

    @Test
    @DisplayName("T14 when the directory is down, the last known answer is used, however old")
    void lastKnownGood() {
        TenantDirectory directory = directory(Duration.ofSeconds(60));
        directory.find("acme-labs");
        server.stop(0);
        server = null;

        clock.advance(Duration.ofHours(2));

        assertThat(directory.find("acme-labs").orElseThrow().status()).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("T14 when the directory is down and nothing is known, the client says so")
    void unavailable() {
        TenantDirectory directory = directory(Duration.ofSeconds(60));
        server.stop(0);
        server = null;

        assertThatThrownBy(() -> directory.find("acme-labs")).isInstanceOf(TenantDirectoryUnavailableException.class);
    }

    @Test
    @DisplayName("T16 the oldest cache age grows past the lifetime while the directory is down")
    void oldestCacheAge() {
        TenantDirectory directory = directory(Duration.ofSeconds(60));
        assertThat(directory.oldestCacheAge()).isEqualTo(Duration.ZERO);
        directory.find("acme-labs");
        server.stop(0);
        server = null;

        clock.advance(Duration.ofSeconds(90));
        directory.find("acme-labs");

        assertThat(directory.oldestCacheAge()).isEqualTo(Duration.ofSeconds(90));
    }

    private TenantDirectory directory(Duration ttl) {
        return new TenantDirectory(url(), () -> "service-token", ttl, clock, HttpClient.newHttpClient());
    }

    private URI url() {
        int port = server == null ? 1 : server.getAddress().getPort();
        return URI.create("http://127.0.0.1:" + port);
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
