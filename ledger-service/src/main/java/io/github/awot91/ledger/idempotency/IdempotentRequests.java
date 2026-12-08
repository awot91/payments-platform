package io.github.awot91.ledger.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;

import io.github.awot91.ledger.error.LedgerException;
import io.github.awot91.ledger.error.LedgerException.Reason;
import io.github.awot91.ledger.error.Problems;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes a request safe to send more than once. The first request with a given key does the work and its answer is
 * stored. Every later request with that key gets the stored answer back.
 */
@Service
public class IdempotentRequests {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public IdempotentRequests(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * One transaction covers the key, the money and the stored answer. They are saved together or not at all, so a
     * crash at any point leaves either a finished payment that can be replayed or no trace of it.
     */
    @Transactional
    public StoredResponse runOnce(String key, String operation, Object request, Supplier<?> work) {
        String hash = hash(operation, request);
        if (!claim(key, hash)) {
            return replay(key, hash);
        }
        StoredResponse response = perform(work);
        store(key, response);
        return response;
    }

    /**
     * Returns true for the first request with this key. If another request with the same key is still running,
     * Postgres makes this INSERT wait until that one commits (false: replay it) or rolls back (true: our turn).
     */
    private boolean claim(String key, String hash) {
        return jdbc.sql("""
                        INSERT INTO idempotency_keys (key, request_hash)
                        VALUES (:key, :hash)
                        ON CONFLICT (key) DO NOTHING
                        """)
                .param("key", key)
                .param("hash", hash)
                .update() == 1;
    }

    private StoredResponse replay(String key, String hash) {
        return jdbc.sql("SELECT request_hash, response_status, response_body FROM idempotency_keys WHERE key = :key")
                .param("key", key)
                .query((rs, row) -> {
                    if (!rs.getString("request_hash").equals(hash)) {
                        throw new LedgerException(Reason.IDEMPOTENCY_KEY_REUSED,
                                "This Idempotency-Key was already used for a different request");
                    }
                    return new StoredResponse(rs.getInt("response_status"), rs.getString("response_body"), true);
                })
                .single();
    }

    /** A refusal is an answer too. Storing it means a late duplicate cannot succeed after the client was told no. */
    private StoredResponse perform(Supplier<?> work) {
        try {
            return new StoredResponse(201, json.writeValueAsString(work.get()), false);
        } catch (LedgerException refusal) {
            ProblemDetail problem = Problems.describe(refusal);
            return new StoredResponse(problem.getStatus(), json.writeValueAsString(problem), false);
        }
    }

    private void store(String key, StoredResponse response) {
        jdbc.sql("UPDATE idempotency_keys SET response_status = :status, response_body = :body WHERE key = :key")
                .param("status", response.status())
                .param("body", response.body())
                .param("key", key)
                .update();
    }

    /** A fingerprint of what was asked for, so a key cannot be reused for a different payment by mistake. */
    private String hash(String operation, Object request) {
        String text = operation + " " + json.writeValueAsString(request);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime must provide SHA-256", e);
        }
    }
}
