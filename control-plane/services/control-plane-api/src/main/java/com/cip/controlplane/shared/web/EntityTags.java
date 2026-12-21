package com.cip.controlplane.shared.web;

import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.ProblemType;

/**
 * Entity tags for optimistic concurrency over HTTP (spec 010 FR-010-8, plan D8): a resource's version as a strong
 * {@code ETag} ({@code "<n>"}), and {@code If-Match} read back into the version the client expects.
 */
public final class EntityTags {

    private static final Pattern STRONG = Pattern.compile("\"(\\d{1,18})\"");

    private EntityTags() {
    }

    public static String of(long version) {
        return "\"" + version + "\"";
    }

    /**
     * The version an {@code If-Match} header asks for: empty when the header is absent or {@code *} (no condition);
     * otherwise exactly one strong tag of this service. Anything else (weak or several tags, garbage) cannot match
     * and is answered with 412 (RFC 9110 §13.1.1).
     */
    public static OptionalLong expectedVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank() || ifMatch.strip().equals("*")) {
            return OptionalLong.empty();
        }
        Matcher matcher = STRONG.matcher(ifMatch.strip());
        if (!matcher.matches()) {
            throw preconditionFailed();
        }
        return OptionalLong.of(Long.parseLong(matcher.group(1)));
    }

    public static ApiProblemException preconditionFailed() {
        return new ApiProblemException(ProblemType.PRECONDITION_FAILED,
                "The resource was changed since you read it. Read it again and retry.");
    }

}
