package com.cip.controlplane.shared.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.FieldError;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.error.ValidationException;
import com.cip.controlplane.shared.security.CurrentActor;
import com.cip.controlplane.shared.web.Problems;

import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a create request at most once per caller and {@code Idempotency-Key} (FR-001-8, plan section 7, D7).
 *
 * <ol>
 * <li>The key is claimed in its own short transaction, so a concurrent request with the same key sees it at once.
 * <li>The action runs, and its answer is saved with the key in the same transaction: a committed change always
 *     has its saved answer.
 * <li>A refusal ({@link ApiProblemException}) is saved too, so a retry gets the same answer; any other failure
 *     releases the key so the caller can retry.
 * </ol>
 * A repeat with the same body replays the saved answer with {@code Idempotent-Replayed: true}; a different body
 * gets 422 {@code idempotency-key-reused}; a repeat while the first is running gets 409 {@code request-in-progress}.
 */
@Service
public class IdempotentRequests {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final Logger LOG = LoggerFactory.getLogger(IdempotentRequests.class);
    private static final Pattern KEY_FORMAT = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    private final IdempotencyKeyStore store;
    private final CurrentActor currentActor;
    private final IdempotencyProperties properties;
    private final Clock clock;
    private final JsonMapper json;
    private final TransactionTemplate transaction;
    private final TransactionTemplate separateTransaction;

    IdempotentRequests(IdempotencyKeyStore store, CurrentActor currentActor, IdempotencyProperties properties,
            Clock clock, JsonMapper json, PlatformTransactionManager transactionManager) {
        this.store = store;
        this.currentActor = currentActor;
        this.properties = properties;
        this.clock = clock;
        this.json = json;
        this.transaction = new TransactionTemplate(transactionManager);
        this.separateTransaction = new TransactionTemplate(transactionManager);
        this.separateTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * @param key            the {@code Idempotency-Key} header, or {@code null} to run without idempotency
     * @param request        the request body, hashed after canonicalisation
     * @param action         the work; runs inside a transaction together with saving its answer
     * @param replayHeaders  headers to add when replaying a successful answer (for example {@code Location})
     */
    public ResponseEntity<?> execute(String key, String method, String path, Object request,
            Supplier<ResponseEntity<?>> action, Function<Map<String, Object>, HttpHeaders> replayHeaders) {
        if (key == null) {
            return action.get();
        }
        if (!KEY_FORMAT.matcher(key).matches()) {
            throw new ValidationException(List.of(
                    new FieldError(HEADER, "must be 1-100 characters: letters, digits, '_' or '-'")));
        }
        String caller = currentActor.get().id();
        String hash = requestHash(method, path, request, json);
        Instant now = clock.instant();

        Boolean claimed = separateTransaction.execute(status -> store.claim(caller, key, hash, now,
                now.plus(properties.ttl()), now.minus(properties.inProgressTimeout())));
        if (!Boolean.TRUE.equals(claimed)) {
            return answerExisting(caller, key, hash, replayHeaders);
        }

        try {
            return transaction.execute(status -> {
                ResponseEntity<?> response = action.get();
                store.complete(caller, key, response.getStatusCode().value(), json.writeValueAsString(response.getBody()));
                return response;
            });
        } catch (ApiProblemException refused) {
            ResponseEntity<ProblemDetail> problem = Problems.response(refused.type(), refused.detail(),
                    currentRequest(), path, refused.properties(), HttpHeaders.EMPTY);
            separateTransaction.executeWithoutResult(status -> store.complete(caller, key, problem.getStatusCode().value(),
                    json.writeValueAsString(Problems.toMap(problem.getBody()))));
            return problem;
        } catch (RuntimeException failure) {
            separateTransaction.executeWithoutResult(status -> store.release(caller, key));
            throw failure;
        }
    }

    /** SHA-256 of method, path and the body as JSON with keys sorted at every level (plan section 5). */
    public static String requestHash(String method, String path, Object body, JsonMapper json) {
        Object canonical = sortKeys(json.convertValue(body, Object.class));
        String input = method + "\n" + path + "\n" + json.writeValueAsString(canonical);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private ResponseEntity<?> answerExisting(String caller, String key, String hash,
            Function<Map<String, Object>, HttpHeaders> replayHeaders) {
        IdempotencyKeyStore.StoredKey stored = store.find(caller, key).orElse(null);
        if (stored != null && !stored.requestHash().equals(hash)) {
            throw new ApiProblemException(ProblemType.IDEMPOTENCY_KEY_REUSED,
                    "This idempotency key was already used for a different request.");
        }
        if (stored == null || !"DONE".equals(stored.state())) {
            throw new ApiProblemException(ProblemType.REQUEST_IN_PROGRESS,
                    "A request with this idempotency key is still being processed. Retry later.");
        }
        LOG.info("Replaying the saved answer for an idempotency key");
        @SuppressWarnings("unchecked")
        Map<String, Object> body = json.readValue(stored.responseBody(), Map.class);
        int status = stored.responseStatus();
        HttpHeaders headers = new HttpHeaders();
        if (status < 400) {
            headers.addAll(replayHeaders.apply(body));
        }
        headers.set(REPLAYED_HEADER, "true");
        return ResponseEntity.status(status)
                .headers(headers)
                .contentType(status >= 400 ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON)
                .body(body);
    }

    private static Object sortKeys(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), sortKeys(v)));
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(IdempotentRequests::sortKeys).toList();
        }
        return value;
    }

    private static HttpServletRequest currentRequest() {
        return ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
    }
}
