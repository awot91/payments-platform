package io.github.awot91.ledger;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Goes around the application and writes to the tables directly, as a bug or a hurried fix in production might. */
class DatabaseRulesTest extends LedgerApiTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void anUnbalancedEntryCannotBeCommitted() {
        UUID ana = openAccount("Ana", "USD");

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            UUID entry = UUID.randomUUID();
            jdbc.sql("INSERT INTO journal_entries (id, type, currency) VALUES (?, 'DEPOSIT', 'USD')")
                    .param(entry).update();
            insertPosting(entry, USD_CASH, "DEBIT", 500);
            insertPosting(entry, ana, "CREDIT", 499);
        })).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("does not balance");
    }

    @Test
    void historyCannotBeEditedOrDeleted() {
        openAccountWith(1_000);

        for (String change : List.of("UPDATE postings SET amount = 1", "DELETE FROM postings", "TRUNCATE postings",
                "UPDATE journal_entries SET description = 'nothing to see here'")) {
            assertThatThrownBy(() -> jdbc.sql(change).update()).as(change).hasMessageContaining("append-only");
        }
    }

    @Test
    void aBalanceCannotGoNegative() {
        UUID ana = openAccount("Ana", "USD");

        assertThatThrownBy(() -> jdbc.sql("UPDATE accounts SET balance = -1 WHERE id = ?").param(ana).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void insertPosting(UUID entry, UUID account, String direction, long amount) {
        jdbc.sql("""
                        INSERT INTO postings (entry_id, account_id, direction, amount, balance_after)
                        VALUES (?, ?, ?, ?, 0)
                        """)
                .params(entry, account, direction, amount)
                .update();
    }
}
