package com.cip.archfixtures;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.shared.security.Permission;
import com.cip.controlplane.shared.security.RequiresPermission;

/** Outside com.cip.controlplane so component scanning never registers it. Fixture for TS-001-53: one endpoint declares its permission, the other does not. */
@RestController
public class ControllerWithoutPermission {

    @GetMapping("/fixture/declared")
    @RequiresPermission(Permission.TENANT_READ)
    public Map<String, String> declared() {
        return Map.of();
    }

    @GetMapping("/fixture/undeclared")
    public Map<String, String> undeclared() {
        return Map.of();
    }
}
