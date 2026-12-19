package com.cip.controlplane.shared.web;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Gives every request a request id (plan section 9, spec 008 FR-008-3). A safe {@code X-Request-Id} from the caller
 * is kept; a missing or unsafe one is replaced by a random UUID, so a caller cannot inject text into logs or
 * headers. The id is echoed in the response header, put in the log context as {@code request_id} and stored as a
 * request attribute for problem details and audit events.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String ATTRIBUTE = RequestIdFilter.class.getName() + ".requestId";
    public static final String MDC_KEY = "request_id";

    /** Fits {@code request_id varchar(64)} in the control tables. */
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = resolve(request);
        request.setAttribute(ATTRIBUTE, requestId);
        response.setHeader(HEADER, requestId);
        MDC.put(MDC_KEY, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
            // Set by TenantTelemetry during the request; must not leak to the next request on this thread.
            MDC.remove("tenant_id");
        }
    }

    /** Also runs for error dispatches, so logs written while rendering an error keep the request id. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    /** The current request's id; generated if the filter has not run (for example in a unit test). */
    public static String requestId(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof String id ? id : UUID.randomUUID().toString();
    }

    private static String resolve(HttpServletRequest request) {
        if (request.getAttribute(ATTRIBUTE) instanceof String existing) {
            return existing;
        }
        String supplied = request.getHeader(HEADER);
        return supplied != null && SAFE.matcher(supplied).matches() ? supplied : UUID.randomUUID().toString();
    }
}
