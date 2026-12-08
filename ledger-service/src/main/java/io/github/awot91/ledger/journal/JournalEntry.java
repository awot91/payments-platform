package io.github.awot91.ledger.journal;

import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import io.github.awot91.ledger.account.Direction;

/** One event that moved money. Its debits always equal its credits. */
public record JournalEntry(UUID id, EntryType type, Currency currency, String description, UUID reversesEntryId,
                           Instant createdAt, List<Posting> postings) {

    Posting line(Direction direction) {
        return postings.stream()
                .filter(posting -> posting.direction() == direction)
                .findFirst()
                .orElseThrow();
    }
}
