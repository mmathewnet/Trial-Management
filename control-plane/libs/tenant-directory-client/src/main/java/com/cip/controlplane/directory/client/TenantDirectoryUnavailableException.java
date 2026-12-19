package com.cip.controlplane.directory.client;

/** The directory could not be reached and no earlier answer for the tenant is known. */
public class TenantDirectoryUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public TenantDirectoryUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
