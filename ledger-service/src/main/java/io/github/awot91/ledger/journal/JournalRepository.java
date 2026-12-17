package io.github.awot91.ledger.journal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.awot91.ledger.account.Direction;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Adds to the journal and reads it. There is no update or delete here, and the database refuses both. */
@Repository
public class JournalRepository {

    private final JdbcClient jdbc;

    public JournalRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public JournalEntry append(EntryType type, Currency currency, String description, UUID reversesEntryId,
                               List<Posting> postings) {
        UUID id = UUID.randomUUID();
        Instant createdAt = jdbc.sql("""
                        INSERT INTO journal_entries (id, type, currency, description, reverses_entry_id)
                        VALUES (:id, :type, :currency, :description, :reverses)
                        RETURNING created_at
                        """)
                .param("id", id)
                .param("type", type.name())
                .param("currency", currency.getCurrencyCode())
                .param("description", description)
                .param("reverses", reversesEntryId)
                .query((rs, row) -> rs.getObject("created_at", OffsetDateTime.class).toInstant())
                .single();

        for (Posting posting : postings) {
            jdbc.sql("""
                            INSERT INTO postings (entry_id, account_id, direction, amount, balance_after)
                            VALUES (:entry, :account, :direction, :amount, :balanceAfter)
                            """)
                    .param("entry", id)
                    .param("account", posting.accountId())
                    .param("direction", posting.direction().name())
                    .param("amount", posting.amount())
                    .param("balanceAfter", posting.balanceAfter())
                    .update();
        }
        return new JournalEntry(id, type, currency, description, reversesEntryId, createdAt, postings);
    }

    public Optional<JournalEntry> find(UUID id) {
        List<Posting> postings = jdbc.sql("""
                        SELECT account_id, direction, amount, balance_after
                          FROM postings
                         WHERE entry_id = :id
                         ORDER BY id
                        """)
                .param("id", id)
                .query((rs, row) -> new Posting(
                        rs.getObject("account_id", UUID.class),
                        Direction.valueOf(rs.getString("direction")),
                        rs.getLong("amount"),
                        rs.getLong("balance_after")))
                .list();

        return jdbc.sql("""
                        SELECT type, currency, description, reverses_entry_id, created_at
                          FROM journal_entries
                         WHERE id = :id
                        """)
                .param("id", id)
                .query((rs, row) -> new JournalEntry(
                        id,
                        EntryType.valueOf(rs.getString("type")),
                        Currency.getInstance(rs.getString("currency")),
                        rs.getString("description"),
                        rs.getObject("reverses_entry_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        postings))
                .optional();
    }

    public boolean isReversed(UUID entryId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM journal_entries WHERE reverses_entry_id = :id)")
                .param("id", entryId)
                .query(Boolean.class)
                .single();
    }

    /**
     * Pages by "everything before this id" rather than by page number. The index jumps straight to the right place
     * however long the history is, and new payments arriving between pages do not shift the results.
     */
    public Statement statement(UUID accountId, long before, int limit) {
        List<Statement.Line> lines = jdbc.sql("""
                        SELECT p.id, p.entry_id, e.type, e.description, p.direction, p.amount, p.balance_after,
                               e.created_at
                          FROM postings p
                          JOIN journal_entries e ON e.id = p.entry_id
                         WHERE p.account_id = :account
                           AND p.id < :before
                         ORDER BY p.id DESC
                         LIMIT :limit
                        """)
                .param("account", accountId)
                .param("before", before)
                .param("limit", limit)
                .query((rs, row) -> new Statement.Line(
                        rs.getLong("id"),
                        rs.getObject("entry_id", UUID.class),
                        EntryType.valueOf(rs.getString("type")),
                        rs.getString("description"),
                        Direction.valueOf(rs.getString("direction")),
                        rs.getLong("amount"),
                        rs.getLong("balance_after"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
        return new Statement(lines, lines.size() < limit ? null : lines.getLast().id());
    }

    /** Adds up the whole journal, so it gets slower as history grows. Run it on a schedule, not on every request. */
    public TrialBalance trialBalance() {
        List<TrialBalance.Total> totals = jdbc.sql("""
                        SELECT e.currency,
                               coalesce(sum(p.amount) FILTER (WHERE p.direction = 'DEBIT'), 0)  AS debits,
                               coalesce(sum(p.amount) FILTER (WHERE p.direction = 'CREDIT'), 0) AS credits
                          FROM postings p
                          JOIN journal_entries e ON e.id = p.entry_id
                         GROUP BY e.currency
                         ORDER BY e.currency
                        """)
                .query((rs, row) -> new TrialBalance.Total(
                        Currency.getInstance(rs.getString("currency")),
                        rs.getLong("debits"),
                        rs.getLong("credits")))
                .list();

        List<UUID> accountsOutOfStep = jdbc.sql("""
                        SELECT a.id
                          FROM accounts a
                          LEFT JOIN postings p ON p.account_id = a.id
                         GROUP BY a.id
                        HAVING a.balance <> coalesce(sum(
                                   CASE WHEN (a.type = 'ASSET') = (p.direction = 'DEBIT')
                                        THEN p.amount
                                        ELSE -p.amount
                                   END), 0)
                        """)
                .query((rs, row) -> rs.getObject("id", UUID.class))
                .list();

        return TrialBalance.of(totals, accountsOutOfStep);
    }
}
