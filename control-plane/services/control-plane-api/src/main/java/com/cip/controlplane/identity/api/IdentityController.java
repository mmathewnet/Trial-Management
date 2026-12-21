package com.cip.controlplane.identity.api;

import java.util.UUID;

import org.springframework.http.ResponseEntity;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.identity.application.IdentityAdministration;
import com.cip.controlplane.identity.application.IdentityStatus;
import com.cip.controlplane.identity.application.TenantIdentityService;
import com.cip.controlplane.job.application.JobDetails;
import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;

/** Platform API for tenant identity (spec 003 v1, plan D6, D12). HTTP only. */
@RestController
public class IdentityController {

    private final TenantIdentityService identity;
    private final IdentityAdministration administration;

    public IdentityController(TenantIdentityService identity, IdentityAdministration administration) {
        this.identity = identity;
        this.administration = administration;
    }

    @GetMapping("/api/v1/tenants/{id}/identity")
    @RequiresPermission(Permission.IDENTITY_READ)
    public IdentityStatus status(@PathVariable UUID id) {
        return identity.status(id);
    }

    /** Recreate or repair the tenant's realm and first admin; resend an unused invite. */
    @PostMapping("/api/v1/tenants/{id}/identity:repair")
    @ApiResponse(responseCode = "202", description = "Repair job queued")
    @RequiresPermission(Permission.IDENTITY_MANAGE)
    public ResponseEntity<JobDetails> repair(@PathVariable UUID id) {
        return ResponseEntity.accepted().body(administration.repair(id));
    }

    @PostMapping("/api/v1/tenants/{id}/users/{userId}:reset-credentials")
    @ApiResponse(responseCode = "202", description = "Password reset email requested")
    @RequiresPermission(Permission.IDENTITY_MANAGE)
    public ResponseEntity<Void> resetCredentials(@PathVariable UUID id, @PathVariable UUID userId) {
        identity.resetCredentials(id, userId);
        return ResponseEntity.accepted().build();
    }
}
