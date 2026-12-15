package com.payrail.idempotency;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.payrail.auth.ApiKeys;
import com.payrail.common.ApiException;

import tools.jackson.databind.ObjectMapper;

/**
 * Makes "create" endpoints safe to retry.
 *
 * The merchant sends a unique Idempotency-Key header with each logical request.
 *  1. CLAIM: INSERT (merchant, key, IN_PROGRESS) ... ON CONFLICT DO NOTHING, in its own
 *     committed transaction. The primary key guarantees only ONE concurrent request wins.
 *  2. If we won: run the action AND save its response in the same transaction, so
 *     "payment created" and "response remembered" can't get out of sync.
 *  3. If we lost: the key exists already.
 *       - different request body  -> 422 (client bug: key reused for another request)
 *       - still IN_PROGRESS        -> 409 (the first attempt is still running; retry later)
 *       - COMPLETED                -> replay the stored response, no second payment.
 *  4. If the action fails, the claim is deleted so the client can retry with the same key.
 */
@Service
public class IdempotencyService {

    /** What an action returns: HTTP status + the response object to serialize. */
    public record Outcome(HttpStatus status, Object body) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate newTx;

    public IdempotencyService(JdbcTemplate jdbc, ObjectMapper json, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public ResponseEntity<String> execute(UUID merchantId, String key, String scope, Object request,
                                          Supplier<Outcome> action) {
        if (key == null || key.isBlank() || key.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key header must be 1-100 characters");
        }
        String requestHash = ApiKeys.sha256(scope + "|" + json.writeValueAsString(request));

        if (!claim(merchantId, key, requestHash)) {
            return replay(merchantId, key, requestHash);
        }
        try {
            return newTx.execute(status -> {
                Outcome outcome = action.get();
                String body = json.writeValueAsString(outcome.body());
                jdbc.update("""
                        UPDATE idempotency_keys
                           SET status = 'COMPLETED', response_code = ?, response_body = ?
                         WHERE merchant_id = ? AND idem_key = ?
                        """, outcome.status().value(), body, merchantId, key);
                return jsonResponse(outcome.status().value(), body, false);
            });
        } catch (RuntimeException e) {
            release(merchantId, key);
            throw e;
        }
    }

    private boolean claim(UUID merchantId, String key, String requestHash) {
        Integer inserted = newTx.execute(status -> jdbc.update("""
                INSERT INTO idempotency_keys (merchant_id, idem_key, request_hash, status)
                VALUES (?, ?, ?, 'IN_PROGRESS')
                ON CONFLICT (merchant_id, idem_key) DO NOTHING
                """, merchantId, key, requestHash));
        return inserted != null && inserted == 1;
    }

    private void release(UUID merchantId, String key) {
        newTx.executeWithoutResult(status -> jdbc.update(
                "DELETE FROM idempotency_keys WHERE merchant_id = ? AND idem_key = ? AND status = 'IN_PROGRESS'",
                merchantId, key));
    }

    private record Stored(String requestHash, String status, Integer code, String body) {
    }

    private ResponseEntity<String> replay(UUID merchantId, String key, String requestHash) {
        List<Stored> rows = jdbc.query("""
                SELECT request_hash, status, response_code, response_body
                  FROM idempotency_keys WHERE merchant_id = ? AND idem_key = ?
                """, (rs, i) -> new Stored(rs.getString(1), rs.getString(2),
                        (Integer) rs.getObject(3), rs.getString(4)), merchantId, key);
        if (rows.isEmpty()) {
            // The first attempt failed and released the key between our INSERT and SELECT.
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_RETRY", "Please retry the request");
        }
        Stored stored = rows.getFirst();
        if (!stored.requestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used with a different request");
        }
        if (!"COMPLETED".equals(stored.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "REQUEST_IN_PROGRESS",
                    "A request with this Idempotency-Key is still being processed");
        }
        return jsonResponse(stored.code(), stored.body(), true);
    }

    private static ResponseEntity<String> jsonResponse(int status, String body, boolean replayed) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotent-Replayed", String.valueOf(replayed))
                .body(body);
    }
}
