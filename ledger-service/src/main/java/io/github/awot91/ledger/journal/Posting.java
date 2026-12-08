package io.github.awot91.ledger.journal;

import java.util.UUID;

import io.github.awot91.ledger.account.Direction;

/** One line of a journal entry: what happened to one account, and the balance it left behind. */
public record Posting(UUID accountId, Direction direction, long amount, long balanceAfter) {
}
