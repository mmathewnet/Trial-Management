package com.cip.controlplane.shared.web;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.FieldError;
import com.cip.controlplane.shared.error.ProblemType;

import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Turns every exception raised while handling a request into an RFC 9457 problem (constitution 2.3). Exception
 * messages are logged on the server, never sent to the client (root CLAUDE.md §5.6, TS-001-35).
 */
@RestControllerAdvice
public class ProblemDetailsAdvice extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ProblemDetailsAdvice.class);

    /** Errors our own code reports on purpose: their detail text is written for the client. */
    @ExceptionHandler(ApiProblemException.class)
    public ResponseEntity<ProblemDetail> handleApiProblem(ApiProblemException ex, HttpServletRequest request) {
        LOG.info("Request refused: {}", ex.type().slug());
        return Problems.response(ex.type(), ex.detail(), request, request.getRequestURI(), ex.properties(),
                HttpHeaders.EMPTY);
    }

    /** Anything unexpected: logged with its stack trace, answered with a generic 500. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
        LOG.error("Unhandled error", ex);
        return Problems.response(ProblemType.INTERNAL_ERROR, request, request.getRequestURI());
    }

    /** Bean Validation failures on a request body: one entry per invalid field, without the rejected value. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldError> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> new FieldError(e.getField(), e.getDefaultMessage()))
                .toList();
        return widen(Problems.validation(servletRequest(request), errors));
    }

    /**
     * An unreadable body: too large while streaming (413), an unknown property (422 naming it, plan section 10), or
     * anything else (422 without details, since parser messages reveal internals).
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        HttpServletRequest servletRequest = servletRequest(request);
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof RequestBodyTooLargeException) {
                return widen(Problems.response(ProblemType.PAYLOAD_TOO_LARGE, servletRequest,
                        servletRequest.getRequestURI()));
            }
            if (cause instanceof UnrecognizedPropertyException unknown) {
                return widen(Problems.validation(servletRequest,
                        List.of(new FieldError(unknown.getPropertyName(), "is not a known property"))));
            }
        }
        return handleExceptionInternal(ex, null, headers, status, request);
    }

    /** A malformed id in the path is answered exactly like an unknown id (plan section 9, TS-001-37). */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (ex instanceof MethodArgumentTypeMismatchException mismatch
                && mismatch.getParameter().hasParameterAnnotation(PathVariable.class)) {
            HttpServletRequest servletRequest = servletRequest(request);
            return widen(Problems.response(ProblemType.NOT_FOUND, servletRequest, servletRequest.getRequestURI()));
        }
        return handleExceptionInternal(ex, null, headers, status, request);
    }

    /** Every other framework error: a generic problem for its status, keeping headers such as {@code Allow}. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        ProblemType type = ProblemType.forStatus(statusCode.value());
        if (type == ProblemType.INTERNAL_ERROR) {
            LOG.error("Request failed", ex);
        } else {
            LOG.debug("Request refused: {}", type.slug(), ex);
        }
        HttpServletRequest servletRequest = servletRequest(request);
        return widen(Problems.response(type, Problems.defaultDetail(type), servletRequest,
                servletRequest.getRequestURI(), Map.of(), headers));
    }

    private static HttpServletRequest servletRequest(WebRequest request) {
        return ((NativeWebRequest) request).getNativeRequest(HttpServletRequest.class);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ResponseEntity<Object> widen(ResponseEntity<ProblemDetail> response) {
        return (ResponseEntity) response;
    }
}
