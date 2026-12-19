package com.cip.controlplane.tenant.api;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.CreatedTenant;
import com.cip.controlplane.tenant.application.TenantDetails;
import com.cip.controlplane.tenant.application.TenantService;

import jakarta.validation.Valid;

/** Platform API for tenants (spec 001, plan section 9). HTTP only: every rule lives in {@link TenantService}. */
@RestController
@RequestMapping(TenantController.BASE)
public class TenantController {

    static final String BASE = "/api/v1/tenants";

    private final TenantService tenants;

    public TenantController(TenantService tenants) {
        this.tenants = tenants;
    }

    @PostMapping
    @RequiresPermission(Permission.TENANT_CREATE)
    public ResponseEntity<CreateTenantResponse> create(@Valid @RequestBody CreateTenantRequest request) {
        CreatedTenant created = tenants.create(new CreateTenantCommand(
                request.slug(), request.displayName(), request.planCode(), request.firstAdminEmail()));
        return ResponseEntity.accepted()
                .location(URI.create(BASE + "/" + created.tenantId()))
                .body(new CreateTenantResponse(created.tenantId(), created.jobId(), created.status()));
    }

    @GetMapping("/{id}")
    @RequiresPermission(Permission.TENANT_READ)
    public TenantDetailResponse get(@PathVariable UUID id) {
        TenantDetails t = tenants.get(id);
        TenantDetailResponse.CurrentJob job = t.currentJob() == null ? null
                : new TenantDetailResponse.CurrentJob(t.currentJob().id(), t.currentJob().type(), t.currentJob().status());
        return new TenantDetailResponse(t.id(), t.slug(), t.displayName(), t.planCode(), t.status(), t.subdomain(),
                t.firstAdminEmail(), t.createdAt(), t.updatedAt(), job);
    }
}
