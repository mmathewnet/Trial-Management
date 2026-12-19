package com.cip.controlplane.directory.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Servlet filter for data-plane services: lets a request through only for a tenant that may use the service.
 *
 * <ul>
 * <li>{@code ACTIVE}: everything passes.
 * <li>{@code SUSPENDED}: read-only (spec 001 FR-001-5): {@code GET}, {@code HEAD} and {@code OPTIONS} pass; any
 *     other method gets 403 {@code /problems/tenant-suspended}.
 * <li>Any other status (not yet provisioned, failed): 403 {@code /problems/tenant-not-active}.
 * <li>Unknown tenant: 404 {@code /problems/tenant-not-found}.
 * <li>Directory unreachable with nothing known: 503 {@code /problems/service-unavailable}.
 * </ul>
 * The tenant is stored as request attribute {@link #TENANT_ATTRIBUTE} for the service to use.
 */
public class TenantStatusFilter implements Filter {

    public static final String TENANT_ATTRIBUTE = TenantEntry.class.getName();

    private static final Logger LOG = LoggerFactory.getLogger(TenantStatusFilter.class);
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final TenantDirectory directory;
    private final Function<HttpServletRequest, String> slugOfRequest;

    /**
     * @param slugOfRequest finds the tenant slug of a request, from trusted information only (for example the
     *                      verified token's issuer or the host name), never from a client-chosen parameter
     */
    public TenantStatusFilter(TenantDirectory directory, Function<HttpServletRequest, String> slugOfRequest) {
        this.directory = directory;
        this.slugOfRequest = slugOfRequest;
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;

        Optional<TenantEntry> entry;
        try {
            entry = directory.find(slugOfRequest.apply(request));
        } catch (TenantDirectoryUnavailableException e) {
            LOG.error("Tenant directory unavailable", e);
            problem(response, 503, "service-unavailable", "Service temporarily unavailable",
                    "The service is temporarily unavailable. Try again later.");
            return;
        }
        if (entry.isEmpty()) {
            problem(response, 404, "tenant-not-found", "Tenant not found", "No tenant is known for this request.");
            return;
        }
        TenantEntry tenant = entry.get();
        if (tenant.isSuspended() && !READ_METHODS.contains(request.getMethod())) {
            problem(response, 403, "tenant-suspended", "Tenant suspended",
                    "This tenant is suspended: its data can be read but not changed.");
            return;
        }
        if (!tenant.isActive() && !tenant.isSuspended()) {
            problem(response, 403, "tenant-not-active", "Tenant not active", "This tenant is not available yet.");
            return;
        }
        request.setAttribute(TENANT_ATTRIBUTE, tenant);
        chain.doFilter(request, response);
    }

    private static void problem(HttpServletResponse response, int status, String type, String title, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        // Only fixed text: nothing from the request is written back.
        response.getWriter().write("{\"type\":\"/problems/" + type + "\",\"title\":\"" + title + "\",\"status\":"
                + status + ",\"detail\":\"" + detail + "\"}");
    }
}
