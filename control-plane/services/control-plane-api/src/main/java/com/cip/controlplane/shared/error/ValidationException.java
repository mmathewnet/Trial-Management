package com.cip.controlplane.shared.error;

import java.util.List;
import java.util.Map;

/** Request data that fails a rule checked by application code, reported as {@code validation-error} (422). */
public class ValidationException extends ApiProblemException {

    private static final long serialVersionUID = 1L;

    public static final String DETAIL = "The request is not valid.";

    public ValidationException(List<FieldError> errors) {
        super(ProblemType.VALIDATION_ERROR, DETAIL, Map.of("errors", List.copyOf(errors)));
    }
}
