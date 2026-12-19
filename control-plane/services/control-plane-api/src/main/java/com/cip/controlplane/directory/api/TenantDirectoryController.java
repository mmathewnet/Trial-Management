package com.cip.controlplane.directory.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;
import com.cip.controlplane.tenant.application.DirectoryEntry;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Internal tenant directory for data-plane services (ADR-010, plan section 8). Service tokens with scope
 * {@code directory:read} only; end-user tokens, even a Platform admin's, get 403 (TS-001-39). Read through
 * {@code libs/tenant-directory-client}.
 */
@RestController
public class TenantDirectoryController {

    private final TenantService tenants;

    public TenantDirectoryController(TenantService tenants) {
        this.tenants = tenants;
    }

    @GetMapping("/internal/v1/tenant-directory/{slug}")
    @RequiresPermission(Permission.DIRECTORY_READ)
    public DirectoryEntry entry(@PathVariable String slug) {
        return tenants.directoryEntry(slug);
    }
}
