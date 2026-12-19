package com.cip.controlplane.shared.web;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.error.ResourceNotFoundException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Builds RFC 9457 problem responses (constitution 2.3, plan section 9). Only fixed text and the caller's own
 * request path and id go into a problem: never an exception message, SQL, class name or host name (TS-001-35).
 */
public final class Problems {

    public static final String REQUEST_ID = "requestId";
    public static final String ERRORS = "errors";

    private Problems() {
    }

    /** A field-level validation error: the field name and a fixed message, never the rejected value. */
    public record FieldError(String field, String message) {
    }

    public static ResponseEntity<ProblemDetail> response(ProblemType type, String detail, HttpServletRequest request,
            String path, Map<String, Object> properties, HttpHeaders headers) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(type.status()), detail);
        problem.setType(type.uri());
        problem.setTitle(type.title());
        if (path != null) {
            problem.setInstance(URI.create(path));
        }
        properties.forEach(problem::setProperty);
        problem.setProperty(REQUEST_ID, RequestIdFilter.requestId(request));
        return ResponseEntity.status(type.status()).headers(headers).body(problem);
    }

    public static ResponseEntity<ProblemDetail> response(ProblemType type, HttpServletRequest request, String path) {
        return response(type, defaultDetail(type), request, path, Map.of(), HttpHeaders.EMPTY);
    }

    public static ResponseEntity<ProblemDetail> validation(HttpServletRequest request, List<FieldError> errors) {
        return response(ProblemType.VALIDATION_ERROR, defaultDetail(ProblemType.VALIDATION_ERROR), request,
                request.getRequestURI(), Map.of(ERRORS, errors), HttpHeaders.EMPTY);
    }

    /** The problem as JSON members, for code that writes the response itself (security filters). */
    public static Map<String, Object> toMap(ProblemDetail problem) {
        Map<String, Object> members = new LinkedHashMap<>();
        members.put("type", problem.getType().toString());
        members.put("title", problem.getTitle());
        members.put("status", problem.getStatus());
        members.put("detail", problem.getDetail());
        if (problem.getInstance() != null) {
            members.put("instance", problem.getInstance().toString());
        }
        if (problem.getProperties() != null) {
            members.putAll(problem.getProperties());
        }
        return members;
    }

    /** Fixed detail text for problems raised by the framework rather than by our own code. */
    public static String defaultDetail(ProblemType type) {
        return switch (type) {
            case VALIDATION_ERROR -> "The request is not valid.";
            case NOT_FOUND -> ResourceNotFoundException.DETAIL;
            case METHOD_NOT_ALLOWED -> "This method is not supported for this resource.";
            case NOT_ACCEPTABLE -> "The requested response format is not available.";
            case UNSUPPORTED_MEDIA_TYPE -> "Send the request body as application/json.";
            case PAYLOAD_TOO_LARGE -> "The request body is too large.";
            case UNAUTHENTICATED -> "A valid access token is required.";
            case FORBIDDEN -> "You are not allowed to perform this operation.";
            case SERVICE_UNAVAILABLE -> "The service is temporarily unavailable. Try again later.";
            case INTERNAL_ERROR -> "An unexpected error occurred. Quote the request id when reporting it.";
            default -> type.title() + ".";
        };
    }
}
