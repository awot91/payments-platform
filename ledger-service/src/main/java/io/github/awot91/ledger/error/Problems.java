package io.github.awot91.ledger.error;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Turns a refusal into the standard error body for HTTP APIs (RFC 9457), plus a "reason" that code can switch on. */
public final class Problems {

    private Problems() {
    }

    public static ProblemDetail describe(LedgerException refusal) {
        // No default branch on purpose: adding a Reason without choosing its status will not compile.
        HttpStatus status = switch (refusal.reason()) {
            case ACCOUNT_NOT_FOUND, ENTRY_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case INSUFFICIENT_FUNDS, CURRENCY_MISMATCH, CURRENCY_NOT_SUPPORTED, INVALID_ACCOUNTS, NOT_REVERSIBLE,
                 IDEMPOTENCY_KEY_REUSED -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, refusal.getMessage());
        problem.setProperty("reason", refusal.reason().name());
        return problem;
    }
}
