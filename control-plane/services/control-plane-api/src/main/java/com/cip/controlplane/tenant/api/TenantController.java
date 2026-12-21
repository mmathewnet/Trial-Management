package com.cip.controlplane.tenant.api;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpHeaders;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.shared.idempotency.IdempotentRequests;
import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;
import com.cip.controlplane.shared.web.EntityTags;
import com.cip.controlplane.tenant.application.TenantDetails;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.CreatedTenant;
import com.cip.controlplane.tenant.application.StatusHistoryEntry;
import com.cip.controlplane.tenant.application.TenantPage;
import com.cip.controlplane.tenant.application.TenantSummary;
import com.cip.controlplane.tenant.application.TenantDetails;
import com.cip.controlplane.tenant.application.TenantService;

import jakarta.validation.Valid;

/** Platform API for tenants (spec 001, plan section 9). HTTP only: every rule lives in {@link TenantService}. */
@RestController
@RequestMapping(TenantController.BASE)
public class TenantController {

    static final String BASE = "/api/v1/tenants";

    private final TenantService tenants;
    private final IdempotentRequests idempotency;

    public TenantController(TenantService tenants, IdempotentRequests idempotency) {
        this.tenants = tenants;
        this.idempotency = idempotency;
    }

    /** Create a tenant; an {@code Idempotency-Key} makes retries safe (FR-001-8). */
    @PostMapping
    @RequiresPermission(Permission.TENANT_CREATE)
    // The idempotency wrapper hides the body's type from springdoc: declared here so openapi.yaml shows the real
    // answer (spec 010 AC-010-2; corrected in 010-T07).
    @ApiResponse(responseCode = "202", description = "Tenant requested; provisioning runs as a job",
            headers = @Header(name = "Location", description = "The new tenant", schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CreateTenantResponse.class)))
    public ResponseEntity<?> create(
            @RequestHeader(name = IdempotentRequests.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateTenantRequest request) {
        return idempotency.execute(idempotencyKey, "POST", BASE, request, () -> doCreate(request),
                TenantController::locationOf);
    }

    private ResponseEntity<CreateTenantResponse> doCreate(CreateTenantRequest request) {
        CreatedTenant created = tenants.create(new CreateTenantCommand(
                request.slug(), request.displayName(), request.planCode(), request.firstAdminEmail()));
        return ResponseEntity.accepted()
                .location(location(created.tenantId()))
                .body(new CreateTenantResponse(created.tenantId(), created.jobId(), created.status()));
    }

    /** The Location of a replayed create, from its saved body. */
    private static HttpHeaders locationOf(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        if (body.get("tenantId") instanceof String id) {
            headers.setLocation(location(UUID.fromString(id)));
        }
        return headers;
    }

    private static URI location(UUID tenantId) {
        return URI.create(BASE + "/" + tenantId);
    }

    /** Search and list (plan section 6, D5). */
    @GetMapping
    @RequiresPermission(Permission.TENANT_READ)
    public TenantListResponse list(
            @RequestParam(name = "query", required = false) String query,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "page[size]", required = false) String pageSize,
            @RequestParam(name = "page[after]", required = false) String after) {
        TenantPage page = tenants.list(query, status, pageSize, after);
        return new TenantListResponse(page.items(), new TenantListResponse.Page(page.next()));
    }

    /** Status history, newest first (FR-001-7). */
    @GetMapping("/{id}/history")
    @RequiresPermission(Permission.TENANT_READ)
    public HistoryResponse history(@PathVariable UUID id) {
        return new HistoryResponse(tenants.history(id));
    }

    public record TenantListResponse(List<TenantSummary> items, Page page) {
        public record Page(String next) {
        }
    }

    public record HistoryResponse(List<StatusHistoryEntry> items) {
    }

    /** The tenant, with its version as {@code ETag} for {@code If-Match} on later changes (spec 010 D8). */
    @GetMapping("/{id}")
    @RequiresPermission(Permission.TENANT_READ)
    @ApiResponse(responseCode = "200", description = "The tenant", headers = @Header(name = "ETag",
            description = "Version of the tenant; send it as If-Match on :suspend and :reactivate", schema = @Schema(type = "string")))
    public ResponseEntity<TenantDetailResponse> get(@PathVariable UUID id) {
        return withTag(tenants.get(id));
    }

    /**
     * Suspend: the tenant becomes read-only (FR-001-5, plan D6). Synchronous, so 200 with the tenant. With
     * {@code If-Match}, only if the tenant is unchanged since it was read: else 412 and nothing changes.
     */
    @PostMapping("/{id}:suspend")
    @RequiresPermission(Permission.TENANT_SUSPEND)
    @ApiResponse(responseCode = "200", description = "The suspended tenant", headers = @Header(name = "ETag",
            description = "New version of the tenant", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "412", description = "If-Match does not match the tenant's current version; nothing changed",
            content = @Content(mediaType = "application/problem+json"))
    public ResponseEntity<TenantDetailResponse> suspend(@PathVariable UUID id,
            @Parameter(description = "ETag from GET /tenants/{id}; optional") @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody StatusChangeRequest request) {
        return withTag(tenants.suspend(id, request.reason(), EntityTags.expectedVersion(ifMatch)));
    }

    /** Reactivate: writes are allowed again (FR-001-6). {@code If-Match} as for suspend. */
    @PostMapping("/{id}:reactivate")
    @RequiresPermission(Permission.TENANT_REACTIVATE)
    @ApiResponse(responseCode = "200", description = "The reactivated tenant", headers = @Header(name = "ETag",
            description = "New version of the tenant", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "412", description = "If-Match does not match the tenant's current version; nothing changed",
            content = @Content(mediaType = "application/problem+json"))
    public ResponseEntity<TenantDetailResponse> reactivate(@PathVariable UUID id,
            @Parameter(description = "ETag from GET /tenants/{id}; optional") @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody StatusChangeRequest request) {
        return withTag(tenants.reactivate(id, request.reason(), EntityTags.expectedVersion(ifMatch)));
    }

    private static ResponseEntity<TenantDetailResponse> withTag(TenantDetails tenant) {
        return ResponseEntity.ok().eTag(EntityTags.of(tenant.version())).body(toResponse(tenant));
    }

    private static TenantDetailResponse toResponse(TenantDetails t) {
        TenantDetailResponse.CurrentJob job = t.currentJob() == null ? null
                : new TenantDetailResponse.CurrentJob(t.currentJob().id(), t.currentJob().type(), t.currentJob().status());
        return new TenantDetailResponse(t.id(), t.slug(), t.displayName(), t.planCode(), t.status(), t.subdomain(),
                t.firstAdminEmail(), t.createdAt(), t.updatedAt(), job);
    }
}
