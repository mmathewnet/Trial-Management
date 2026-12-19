package com.cip.controlplane.shared.error;

import java.util.Map;
import java.util.Objects;

/**
 * An error that application code reports to the client as an RFC 9457 problem. The {@code detail} is sent to the
 * client as written, so it must be a fixed, human-readable sentence: never request data, SQL, personal data or a
 * cause's message. Extra members (for example the current status) go in {@code properties}.
 */
public class ApiProblemException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ProblemType type;
    private final String detail;
    private final transient Map<String, Object> properties;

    public ApiProblemException(ProblemType type, String detail) {
        this(type, detail, Map.of(), null);
    }

    public ApiProblemException(ProblemType type, String detail, Throwable cause) {
        this(type, detail, Map.of(), cause);
    }

    public ApiProblemException(ProblemType type, String detail, Map<String, Object> properties) {
        this(type, detail, properties, null);
    }

    public ApiProblemException(ProblemType type, String detail, Map<String, Object> properties, Throwable cause) {
        super(type.slug(), cause);
        this.type = Objects.requireNonNull(type, "type");
        this.detail = Objects.requireNonNull(detail, "detail");
        this.properties = Map.copyOf(properties);
    }

    public ProblemType type() {
        return type;
    }

    public String detail() {
        return detail;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
