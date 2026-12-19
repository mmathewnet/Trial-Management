package com.cip.controlplane.support;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;

import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;

import com.cip.controlplane.directory.client.ClientCredentialsTokens;
import com.cip.controlplane.directory.client.TenantDirectory;
import com.cip.controlplane.directory.client.TenantStatusFilter;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Test-only stand-in for a data-plane service (test spec section 2, TS-001-43): a bare embedded Tomcat whose only
 * knowledge of tenants is {@code libs/tenant-directory-client}, authenticated as client {@code dp-service}. It has
 * no database connection and no other credentials. Every request it lets through answers 200.
 *
 * <p>The tenant slug comes from header {@code X-Tenant-Slug} to keep the stub small; a real data-plane service
 * takes it from trusted information such as the verified token's issuer.
 */
public final class StubDataPlane implements AutoCloseable {

    public static final String SLUG_HEADER = "X-Tenant-Slug";

    private final Tomcat tomcat = new Tomcat();
    private final TenantDirectory directory;

    public StubDataPlane(URI controlPlaneUrl, java.time.Duration cacheTtl) {
        ClientCredentialsTokens tokens = new ClientCredentialsTokens(
                URI.create(KeycloakTestServer.issuer(KeycloakTestServer.PLATFORM) + "/protocol/openid-connect/token"),
                "dp-service", KeycloakTestServer.clientSecret("dp-service"));
        this.directory = new TenantDirectory(controlPlaneUrl, tokens, cacheTtl, java.time.Clock.systemUTC(),
                java.net.http.HttpClient.newHttpClient());
        try {
            tomcat.setBaseDir(Files.createTempDirectory("stub-data-plane").toString());
            tomcat.setPort(0);
            Context context = tomcat.addContext("", null);
            Tomcat.addServlet(context, "data", new OkServlet()).addMapping("/*");

            FilterDef filter = new FilterDef();
            filter.setFilterName("tenantStatus");
            filter.setFilter(new TenantStatusFilter(directory, request -> request.getHeader(SLUG_HEADER)));
            context.addFilterDef(filter);
            FilterMap mapping = new FilterMap();
            mapping.setFilterName("tenantStatus");
            mapping.addURLPattern("/*");
            context.addFilterMap(mapping);

            tomcat.getConnector();
            tomcat.start();
        } catch (IOException | LifecycleException e) {
            throw new IllegalStateException("Stub data plane did not start", e);
        }
    }

    public String url() {
        return "http://localhost:" + tomcat.getConnector().getLocalPort();
    }

    public TenantDirectory directory() {
        return directory;
    }

    @Override
    public void close() {
        try {
            tomcat.stop();
            tomcat.destroy();
        } catch (LifecycleException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class OkServlet extends HttpServlet {
        private static final long serialVersionUID = 1L;

        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.setStatus(200);
            response.setContentType("application/json");
            response.getWriter().write("{\"ok\":true}");
        }
    }
}
