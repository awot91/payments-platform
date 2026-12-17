package io.github.awot91.ledger.account;

import java.time.Instant;
import java.util.Currency;
import java.util.UUID;

/** An account and its current balance, in minor units (cents for USD). */
public record Account(UUID id, String name, AccountType type, Currency currency, long balance, Instant createdAt) {

    public long balanceAfter(Direction direction, long amount) {
        return type.balanceAfter(balance, direction, amount);
    }
}
