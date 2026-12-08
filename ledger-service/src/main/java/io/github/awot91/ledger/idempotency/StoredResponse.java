package io.github.awot91.ledger.idempotency;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The answer to a request, kept exactly as it was first sent. */
public record StoredResponse(int status, String body, boolean replayed) {

    public ResponseEntity<String> toResponseEntity() {
        return ResponseEntity.status(status)
                .contentType(status < 400 ? MediaType.APPLICATION_JSON : MediaType.APPLICATION_PROBLEM_JSON)
                .header("Idempotent-Replayed", String.valueOf(replayed))
                .body(body);
    }
}
