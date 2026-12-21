package com.cip.controlplane.migration.api;

import java.util.UUID;

import org.springframework.http.ResponseEntity;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.migration.application.MigrationStatus;
import com.cip.controlplane.migration.application.MigrationStatusQuery;
import com.cip.controlplane.migration.application.WaveService;
import com.cip.controlplane.migration.application.WaveView;
import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;

import jakarta.validation.Valid;

/** Platform API for tenant schema migrations (spec 002, plan 002 section 7). HTTP only. */
@RestController
@RequestMapping("/api/v1/migrations")
public class MigrationController {

    private final MigrationStatusQuery statusQuery;
    private final WaveService waves;

    public MigrationController(MigrationStatusQuery statusQuery, WaveService waves) {
        this.statusQuery = statusQuery;
        this.waves = waves;
    }

    @GetMapping("/status")
    @RequiresPermission(Permission.MIGRATION_READ)
    public MigrationStatus status(
            @RequestParam(name = "version", required = false) String version,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "page[size]", required = false) String pageSize,
            @RequestParam(name = "page[after]", required = false) String after) {
        return statusQuery.status(version, status, pageSize, after);
    }

    @PostMapping("/waves")
    @ApiResponse(responseCode = "202", description = "Wave started; its tenants migrate in batches")
    @RequiresPermission(Permission.MIGRATION_WRITE)
    public ResponseEntity<WaveView> start(@Valid @RequestBody StartWaveRequest request) {
        return ResponseEntity.accepted().body(waves.start(request.targetVersion(), request.batchSize(), request.parallelism()));
    }

    @GetMapping("/waves/{id}")
    @RequiresPermission(Permission.MIGRATION_READ)
    public WaveView wave(@PathVariable UUID id) {
        return waves.view(id);
    }

    @PostMapping("/waves/{id}:pause")
    @RequiresPermission(Permission.MIGRATION_WRITE)
    public WaveView pause(@PathVariable UUID id) {
        return waves.pause(id);
    }

    @PostMapping("/waves/{id}:resume")
    @RequiresPermission(Permission.MIGRATION_WRITE)
    public WaveView resume(@PathVariable UUID id) {
        return waves.resume(id);
    }
}
