package com.cip.controlplane.shared.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UrlPathHelper;

import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.web.Problems;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Enforces {@link RequiresPermission} before a controller method runs (spec 004 FR-004-2). Fails closed: an
 * {@code /api} or {@code /internal} endpoint without the annotation is refused, even though the build-time check
 * (TS-001-53) should already have caught it.
 */
@Component
public class PermissionInterceptor implements HandlerInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(PermissionInterceptor.class);
    private static final UrlPathHelper PATHS = new UrlPathHelper();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        RequiresPermission required = method.getMethodAnnotation(RequiresPermission.class);
        if (required == null) {
            if (isProtectedPath(request)) {
                LOG.error("Endpoint without @RequiresPermission refused: {}", method.getShortLogMessage());
                throw forbidden();
            }
            return true;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!grants(authentication, required.value())) {
            LOG.warn("Permission denied: {} for subject {}", required.value().code(),
                    authentication == null ? "anonymous" : authentication.getName());
            throw forbidden();
        }
        return true;
    }

    private static boolean grants(Authentication authentication, Permission permission) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            if (permission.code().equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isProtectedPath(HttpServletRequest request) {
        String path = PATHS.getPathWithinApplication(request);
        return path.startsWith("/api/") || path.startsWith("/internal/");
    }

    private static ApiProblemException forbidden() {
        return new ApiProblemException(ProblemType.FORBIDDEN, Problems.defaultDetail(ProblemType.FORBIDDEN));
    }
}
