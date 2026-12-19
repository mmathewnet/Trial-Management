package com.cip.controlplane.shared.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The permission a controller method needs (spec 004 FR-004-2). Every endpoint must declare one: an architecture
 * test fails the build otherwise (TS-001-53), and at run time {@link PermissionInterceptor} refuses an
 * {@code /api} or {@code /internal} endpoint without it.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {

    Permission value();
}
