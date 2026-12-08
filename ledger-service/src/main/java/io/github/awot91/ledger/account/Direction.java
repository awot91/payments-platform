package io.github.awot91.ledger.account;

/**
 * The two sides of every journal entry. Neither one means "add" or "subtract" by itself: that depends on the
 * {@link AccountType}.
 */
public enum Direction {
    DEBIT,
    CREDIT
}
