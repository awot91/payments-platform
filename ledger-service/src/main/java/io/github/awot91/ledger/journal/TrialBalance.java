package io.github.awot91.ledger.journal;

import java.util.Currency;
import java.util.List;
import java.util.UUID;

/**
 * The bookkeeper's health check. Debits must equal credits in every currency, and every stored balance must match
 * what its postings add up to.
 */
public record TrialBalance(List<Total> totals, List<UUID> accountsOutOfStep, boolean healthy) {

    public record Total(Currency currency, long debits, long credits) {
    }

    static TrialBalance of(List<Total> totals, List<UUID> accountsOutOfStep) {
        boolean balanced = totals.stream().allMatch(total -> total.debits() == total.credits());
        return new TrialBalance(totals, accountsOutOfStep, balanced && accountsOutOfStep.isEmpty());
    }
}
