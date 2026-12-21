package com.cip.controlplane.shared.security;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The caller's identity and permissions (spec 010 plan D6). HTTP only. */
@RestController
public class MeController {

    private final CurrentUser currentUser;

    public MeController(CurrentUser currentUser) {
        this.currentUser = currentUser;
    }

    /** Every token of realm {@code platform}; tenant-realm tokens get 403 like on every Platform API endpoint. */
    @GetMapping("/api/v1/me")
    @RequiresPermission(Permission.SELF_READ)
    public CurrentUser.Me me() {
        return currentUser.get();
    }
}
