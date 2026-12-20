package com.cip.controlplane.directory.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
 * Servlet filter for data-plane services: lets a request through only with a valid token of the request's own tenant
 * ({@link TenantTokenVerifier}, spec 003 AC-003-2); otherwise 401 {@code /problems/unauthenticated}. Place it before
 * {@link TenantStatusFilter}. The verified token is stored as request attribute {@link #TOKEN_ATTRIBUTE}.
 */
public class TenantTokenFilter implements Filter {

    public static final String TOKEN_ATTRIBUTE = TenantTokenVerifier.VerifiedTenantToken.class.getName();

    private static final Logger LOG = LoggerFactory.getLogger(TenantTokenFilter.class);
    private static final String BEARER = "Bearer ";

    private final TenantTokenVerifier verifier;
    private final Function<HttpServletRequest, String> slugOfRequest;

    /**
     * @param slugOfRequest the tenant slug of the request from its host name (subdomain), never from the token or a
     *                      client-chosen parameter
     */
    public TenantTokenFilter(TenantTokenVerifier verifier, Function<HttpServletRequest, String> slugOfRequest) {
        this.verifier = verifier;
        this.slugOfRequest = slugOfRequest;
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        String header = request.getHeader("Authorization");
        String token = header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length())
                ? header.substring(BEARER.length()).trim() : null;
        try {
            request.setAttribute(TOKEN_ATTRIBUTE, verifier.verify(token, slugOfRequest.apply(request)));
        } catch (InvalidTenantTokenException e) {
            // The failed check only: no token, claim or tenant name.
            LOG.warn("Tenant token refused: {}", e.getMessage());
            problem(response, 401, "unauthenticated", "Authentication required", "A valid access token is required.");
            return;
        } catch (TenantDirectoryUnavailableException e) {
            LOG.error("Tenant directory unavailable", e);
            problem(response, 503, "service-unavailable", "Service temporarily unavailable",
                    "The service is temporarily unavailable. Try again later.");
            return;
        }
        chain.doFilter(request, response);
    }

    private static void problem(HttpServletResponse response, int status, String type, String title, String detail)
            throws IOException {
        response.setStatus(status);
        if (status == 401) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"/problems/" + type + "\",\"title\":\"" + title + "\",\"status\":"
                + status + ",\"detail\":\"" + detail + "\"}");
    }
}
