package io.github.awot91.ledger.journal;

import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.github.awot91.ledger.account.Account;
import io.github.awot91.ledger.account.AccountRepository;
import io.github.awot91.ledger.account.Direction;
import io.github.awot91.ledger.error.LedgerException;
import io.github.awot91.ledger.error.LedgerException.Reason;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only class that moves money.
 *
 * <p>MANDATORY: the caller must already have a transaction open, so the money and the remembered answer are saved
 * together (see IdempotentRequests). Calling this without one fails instead of quietly saving half of the work.
 *
 * <p>noRollbackFor: a LedgerException means "no, and nothing was changed", because every check runs before the first
 * write. The transaction has to stay usable so the caller can store the refusal.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY, noRollbackFor = LedgerException.class)
public class LedgerService {

    private final AccountRepository accounts;
    private final JournalRepository journal;

    public LedgerService(AccountRepository accounts, JournalRepository journal) {
        this.accounts = accounts;
        this.journal = journal;
    }

    /** Money arrives from outside: the business holds more cash, and owes the customer more. */
    public JournalEntry deposit(UUID accountId, long amount, Currency currency, String description) {
        UUID cash = accounts.cashAccount(currency);
        return post(EntryType.DEPOSIT, cash, accountId, amount, currency, description, null);
    }

    /** Money leaves: the business owes the customer less, and holds less cash. */
    public JournalEntry withdraw(UUID accountId, long amount, Currency currency, String description) {
        UUID cash = accounts.cashAccount(currency);
        return post(EntryType.WITHDRAWAL, accountId, cash, amount, currency, description, null);
    }

    /** Money moves between two customers. The business's cash does not change, only who it is owed to. */
    public JournalEntry transfer(UUID fromId, UUID toId, long amount, Currency currency, String description) {
        UUID cash = accounts.cashAccount(currency);
        if (fromId.equals(cash) || toId.equals(cash)) {
            throw new LedgerException(Reason.INVALID_ACCOUNTS,
                    "A transfer is between customers. Use a deposit or a withdrawal to move money in or out");
        }
        return post(EntryType.TRANSFER, fromId, toId, amount, currency, description, null);
    }

    /** Undoes an earlier entry by posting its mirror image. The original is never touched. */
    public JournalEntry reverse(UUID entryId) {
        JournalEntry original = journal.find(entryId)
                .orElseThrow(() -> new LedgerException(Reason.ENTRY_NOT_FOUND, "No entry " + entryId));
        if (original.type() == EntryType.REVERSAL) {
            throw new LedgerException(Reason.NOT_REVERSIBLE, "A reversal cannot be reversed");
        }
        Posting debit = original.line(Direction.DEBIT);
        Posting credit = original.line(Direction.CREDIT);

        // Two reversals of the same entry need the same two locks. The second waits here, then sees the first.
        accounts.lock(debit.accountId(), credit.accountId());
        if (journal.isReversed(entryId)) {
            throw new LedgerException(Reason.NOT_REVERSIBLE, "Entry " + entryId + " was already reversed");
        }
        return post(EntryType.REVERSAL, credit.accountId(), debit.accountId(), debit.amount(), original.currency(),
                "Reversal of " + entryId, entryId);
    }

    private JournalEntry post(EntryType type, UUID debitId, UUID creditId, long amount, Currency currency,
                              String description, UUID reversesEntryId) {
        if (debitId.equals(creditId)) {
            throw new LedgerException(Reason.INVALID_ACCOUNTS, "Money must move between two different accounts");
        }

        // 1. Lock both accounts. Until this transaction ends, nobody else can change either balance.
        Map<UUID, Account> locked = accounts.lock(debitId, creditId);

        // 2. Work out both sides. If the answer is no, it is thrown here, before anything has been written.
        Posting debit = prepare(locked.get(debitId), debitId, Direction.DEBIT, amount, currency);
        Posting credit = prepare(locked.get(creditId), creditId, Direction.CREDIT, amount, currency);

        // 3. Write the entry with its two lines, then both new balances.
        JournalEntry entry = journal.append(type, currency, description, reversesEntryId, List.of(debit, credit));
        accounts.updateBalance(debitId, debit.balanceAfter());
        accounts.updateBalance(creditId, credit.balanceAfter());
        return entry;
    }

    private static Posting prepare(Account account, UUID accountId, Direction direction, long amount,
                                   Currency currency) {
        if (account == null) {
            throw new LedgerException(Reason.ACCOUNT_NOT_FOUND, "No account " + accountId);
        }
        if (!account.currency().equals(currency)) {
            throw new LedgerException(Reason.CURRENCY_MISMATCH,
                    "Account " + accountId + " holds " + account.currency() + ", not " + currency);
        }
        long balanceAfter = account.balanceAfter(direction, amount);
        if (balanceAfter < 0) {
            throw new LedgerException(Reason.INSUFFICIENT_FUNDS, "Account " + accountId + " does not have enough money");
        }
        return new Posting(accountId, direction, amount, balanceAfter);
    }
}
