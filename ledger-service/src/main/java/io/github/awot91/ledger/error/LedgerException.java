package io.github.awot91.ledger.error;

/** The ledger said no, and nothing was changed. Anything unexpected is a different exception and rolls back. */
public class LedgerException extends RuntimeException {

    public enum Reason {
        ACCOUNT_NOT_FOUND,
        ENTRY_NOT_FOUND,
        INSUFFICIENT_FUNDS,
        CURRENCY_MISMATCH,
        CURRENCY_NOT_SUPPORTED,
        INVALID_ACCOUNTS,
        NOT_REVERSIBLE,
        IDEMPOTENCY_KEY_REUSED
    }

    private final Reason reason;

    public LedgerException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
