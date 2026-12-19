package com.cip.controlplane.directory.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Read-only suspension in the data plane (spec 001 FR-001-5 as decided on 19 Dec 2026).
 *
 * <p>Spec 001, task T14.
 */
class TenantStatusFilterTest {

    @ParameterizedTest(name = "{0} tenant, {1} → {2} {3}")
    @CsvSource({
            "ACTIVE,       GET,     200, ",
            "ACTIVE,       POST,    200, ",
            "ACTIVE,       DELETE,  200, ",
            "SUSPENDED,    GET,     200, ",
            "SUSPENDED,    HEAD,    200, ",
            "SUSPENDED,    OPTIONS, 200, ",
            "SUSPENDED,    POST,    403, tenant-suspended",
            "SUSPENDED,    PUT,     403, tenant-suspended",
            "SUSPENDED,    PATCH,   403, tenant-suspended",
            "SUSPENDED,    DELETE,  403, tenant-suspended",
            "PROVISIONING, GET,     403, tenant-not-active",
            "FAILED,       GET,     403, tenant-not-active",
            "REQUESTED,    POST,    403, tenant-not-active",
            "UNKNOWN,      GET,     404, tenant-not-found",
            "DOWN,         GET,     503, service-unavailable"})
    @DisplayName("T14 the filter lets reads through for a suspended tenant and refuses writes")
    void filter(String status, String method, int expected, String problem) throws Exception {
        TenantStatusFilter filter = new TenantStatusFilter(directoryAnswering(status), r -> "acme-labs");
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/data");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(expected);
        if (expected == 200) {
            assertThat(chain.getRequest()).as("request passed on").isNotNull();
            assertThat(request.getAttribute(TenantStatusFilter.TENANT_ATTRIBUTE)).isNotNull();
        } else {
            assertThat(chain.getRequest()).as("request stopped").isNull();
            assertThat(response.getContentType()).startsWith("application/problem+json");
            assertThat(response.getContentAsString()).contains("\"type\":\"/problems/" + problem + "\"");
        }
    }

    private static TenantDirectory directoryAnswering(String status) {
        return new TenantDirectory(URI.create("http://unused.invalid"), () -> "t") {
            @Override
            public Optional<TenantEntry> find(String slug) {
                return switch (status) {
                    case "UNKNOWN" -> Optional.empty();
                    case "DOWN" -> throw new TenantDirectoryUnavailableException("down", null);
                    default -> Optional.of(new TenantEntry(UUID.randomUUID(), slug, status, "tenant_acme_labs",
                            "tenant_acme_labs_rw", "t-acme-labs"));
                };
            }
        };
    }
}
