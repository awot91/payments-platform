package io.github.awot91.ledger.journal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.awot91.ledger.account.Direction;

/** One page of an account's history, newest first. Send "next" back as "before" to get the following page. */
public record Statement(List<Line> lines, Long next) {

    public record Line(long id, UUID entryId, EntryType type, String description, Direction direction, long amount,
                       long balanceAfter, Instant createdAt) {
    }
}
