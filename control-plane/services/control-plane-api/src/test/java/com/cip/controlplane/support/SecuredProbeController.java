package com.cip.controlplane.support;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;

/**
 * Test-only endpoints, one per permission, under the real protected paths, so authentication and permissions can
 * be tested before the tenant endpoints exist (spec 001 task T07). The real endpoints get their full matrix in T16.
 */
@RestController
public class SecuredProbeController {

    public static final String BASE = "/api/v1/tenants/test-probe";

    @GetMapping(BASE + "/read")
    @RequiresPermission(Permission.TENANT_READ)
    public Map<String, String> read() {
        return Map.of("ok", "read");
    }

    @PostMapping(BASE + "/create")
    @RequiresPermission(Permission.TENANT_CREATE)
    public Map<String, String> create() {
        return Map.of("ok", "create");
    }

    @PostMapping(BASE + "/suspend")
    @RequiresPermission(Permission.TENANT_SUSPEND)
    public Map<String, String> suspend() {
        return Map.of("ok", "suspend");
    }

    @PostMapping(BASE + "/reactivate")
    @RequiresPermission(Permission.TENANT_REACTIVATE)
    public Map<String, String> reactivate() {
        return Map.of("ok", "reactivate");
    }

    @GetMapping("/internal/v1/test-probe/directory")
    @RequiresPermission(Permission.DIRECTORY_READ)
    public Map<String, String> directory() {
        return Map.of("ok", "directory");
    }

    /** Deliberately missing @RequiresPermission: must be refused at run time. */
    @GetMapping(BASE + "/unannotated")
    public Map<String, String> unannotated() {
        return Map.of("ok", "unannotated");
    }
}
