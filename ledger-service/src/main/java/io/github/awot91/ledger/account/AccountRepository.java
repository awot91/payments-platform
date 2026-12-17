package io.github.awot91.ledger.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.github.awot91.ledger.error.LedgerException;
import io.github.awot91.ledger.error.LedgerException.Reason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {

    private final JdbcClient jdbc;

    public AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Opens a customer account. It is a liability: the balance is money the business owes the customer. */
    public Account open(String name, Currency currency) {
        return jdbc.sql("""
                        INSERT INTO accounts (id, name, type, currency)
                        VALUES (:id, :name, 'LIABILITY', :currency)
                        RETURNING id, name, type, currency, balance, created_at
                        """)
                .param("id", UUID.randomUUID())
                .param("name", name)
                .param("currency", currency.getCurrencyCode())
                .query(AccountRepository::toAccount)
                .single();
    }

    public Optional<Account> find(UUID id) {
        return jdbc.sql("""
                        SELECT id, name, type, currency, balance, created_at
                          FROM accounts
                         WHERE id = :id
                        """)
                .param("id", id)
                .query(AccountRepository::toAccount)
                .optional();
    }

    /** The account that stands for the business's real cash in this currency. */
    public UUID cashAccount(Currency currency) {
        return jdbc.sql("SELECT id FROM accounts WHERE type = 'ASSET' AND currency = :currency")
                .param("currency", currency.getCurrencyCode())
                .query((rs, row) -> rs.getObject("id", UUID.class))
                .optional()
                .orElseThrow(() -> new LedgerException(Reason.CURRENCY_NOT_SUPPORTED,
                        "This ledger does not hold " + currency));
    }

    /**
     * Locks both accounts and returns their current balances. Until this transaction ends, any other transaction
     * that wants either account has to wait here.
     *
     * <p>ORDER BY id is what prevents deadlocks. If A pays B while B pays A, both transactions ask for the same
     * account first, so one waits for the other instead of each holding what the other needs.
     */
    public Map<UUID, Account> lock(UUID first, UUID second) {
        return jdbc.sql("""
                        SELECT id, name, type, currency, balance, created_at
                          FROM accounts
                         WHERE id IN (:first, :second)
                         ORDER BY id
                           FOR UPDATE
                        """)
                .param("first", first)
                .param("second", second)
                .query(AccountRepository::toAccount)
                .list()
                .stream()
                .collect(Collectors.toMap(Account::id, Function.identity()));
    }

    /** Only safe while this transaction holds the lock taken by {@link #lock}. */
    public void updateBalance(UUID id, long balance) {
        jdbc.sql("UPDATE accounts SET balance = :balance WHERE id = :id")
                .param("balance", balance)
                .param("id", id)
                .update();
    }

    private static Account toAccount(ResultSet rs, int row) throws SQLException {
        return new Account(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                AccountType.valueOf(rs.getString("type")),
                Currency.getInstance(rs.getString("currency")),
                rs.getLong("balance"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
