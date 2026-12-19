package com.cip.controlplane.shared.error;

/**
 * The resource does not exist or the caller may not know it exists. The answer is the same in every case, and the
 * same as for a malformed id, so ids cannot be probed (plan section 9, TS-001-37).
 */
public class ResourceNotFoundException extends ApiProblemException {

    private static final long serialVersionUID = 1L;

    public static final String DETAIL = "The requested resource does not exist.";

    public ResourceNotFoundException() {
        super(ProblemType.NOT_FOUND, DETAIL);
    }
}
