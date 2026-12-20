package com.cip.controlplane.job.application;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;

/**
 * Errors safe to store and show to operators (plan 002 D13): exception type, SQLSTATE and the first line of the
 * root message, at most 2,000 characters, with the tenant's infrastructure names replaced by placeholders. Schema
 * and role names must not appear in API responses or logs (ADR-009 §4.1); nor realm names (plan 001 section 9).
 */
public final class ErrorRedactor {

    static final int MAX_LENGTH = 2000;

    private ErrorRedactor() {
    }

    /** Short, redacted description of the error. */
    public static String summary(Throwable error, List<String> names) {
        Throwable root = error;
        String sqlState = null;
        for (Throwable t = error; t != null; t = t.getCause()) {
            root = t;
            if (sqlState == null && t instanceof SQLException sql && sql.getSQLState() != null) {
                sqlState = sql.getSQLState();
            }
        }
        String message = root.getMessage() == null ? "" : root.getMessage().lines().findFirst().orElse("");
        String text = root.getClass().getSimpleName() + (sqlState == null ? "" : " [SQLSTATE " + sqlState + "]")
                + (message.isEmpty() ? "" : ": " + message);
        text = redact(text, names);
        return text.length() <= MAX_LENGTH ? text : text.substring(0, MAX_LENGTH);
    }

    /** The full stack trace, redacted, for the log. */
    public static String fullTrace(Throwable error, List<String> names) {
        StringWriter out = new StringWriter();
        error.printStackTrace(new PrintWriter(out));
        return redact(out.toString(), names);
    }

    /** Replaces each name, longest first, so a role name such as {@code <schema>_rw} is not half-replaced. */
    static String redact(String text, List<String> names) {
        String result = text;
        List<String> ordered = names.stream().filter(n -> n != null && !n.isBlank())
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        for (String name : ordered) {
            result = result.replace(name, placeholder(name));
        }
        return result;
    }

    private static String placeholder(String name) {
        if (name.startsWith("t-")) {
            return "<realm>";
        }
        return name.endsWith("_rw") ? "<role>" : "<schema>";
    }
}
