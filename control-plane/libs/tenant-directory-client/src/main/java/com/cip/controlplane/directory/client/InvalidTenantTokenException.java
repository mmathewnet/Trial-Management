package com.cip.controlplane.directory.client;

/**
 * A tenant user's token must not be accepted (answer 401). The message names the failed check only, never the token,
 * its claims or the tenant.
 */
public class InvalidTenantTokenException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidTenantTokenException(String check) {
        super(check);
    }
}
