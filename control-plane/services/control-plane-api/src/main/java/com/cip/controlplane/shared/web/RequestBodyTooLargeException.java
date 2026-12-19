package com.cip.controlplane.shared.web;

import java.io.IOException;

/** A request body passed the size limit while it was being read; answered with 413 (plan section 10). */
public class RequestBodyTooLargeException extends IOException {

    private static final long serialVersionUID = 1L;

    public RequestBodyTooLargeException() {
        super("Request body exceeds the size limit");
    }
}
