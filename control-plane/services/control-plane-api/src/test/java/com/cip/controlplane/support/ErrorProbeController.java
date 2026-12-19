package com.cip.controlplane.support;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.error.ResourceNotFoundException;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Test-only endpoints that force each kind of error (spec 001 task T06). Exists only on the test class path.
 * TS-001-37 moves to the real {@code GET /api/v1/tenants/{id}} in task T11.
 */
@RestController
@RequestMapping("/test-only")
public class ErrorProbeController {

    /** Text that must never reach a client: SQL, a schema name, an internal host name. */
    public static final String INTERNAL_DETAIL = "SELECT first_admin_email FROM control.tenants -- db-internal.cip.local:5432";

    @GetMapping("/things/{id}")
    public Map<String, Object> thing(@PathVariable UUID id) {
        throw new ResourceNotFoundException();
    }

    @PostMapping("/things")
    public Map<String, Object> create(@Valid @RequestBody ThingRequest request) {
        return Map.of("name", request.name());
    }

    @GetMapping("/boom")
    public Map<String, Object> boom() {
        throw new IllegalStateException(INTERNAL_DETAIL);
    }

    @GetMapping("/conflict")
    public Map<String, Object> conflict() {
        throw new ApiProblemException(ProblemType.SLUG_TAKEN, "The slug is already in use.",
                new IllegalStateException(INTERNAL_DETAIL));
    }

    @GetMapping("/send-error/{status}")
    public void sendError(@PathVariable int status, HttpServletResponse response) throws IOException {
        response.sendError(status, INTERNAL_DETAIL);
    }

    public record ThingRequest(@NotBlank @Size(max = 10) String name) {
    }
}
