package io.github.awot91.ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class MovingMoneyTest extends LedgerApiTest {

    @Test
    void depositRaisesCashAndTheCustomersBalance() {
        UUID ana = openAccount("Ana", "USD");
        long cashBefore = balance(USD_CASH);

        assertThat(deposit(ana, 10_000).status()).isEqualTo(201);

        assertThat(balance(ana)).isEqualTo(10_000);
        assertThat(balance(USD_CASH)).isEqualTo(cashBefore + 10_000);
    }

    @Test
    void withdrawalPaysOutCash() {
        UUID ana = openAccountWith(1_000);
        long cashBefore = balance(USD_CASH);

        Reply reply = post("/withdrawals", newKey(), Map.of("accountId", ana, "amount", 400, "currency", "USD"));

        assertThat(reply.status()).isEqualTo(201);
        assertThat(balance(ana)).isEqualTo(600);
        assertThat(balance(USD_CASH)).isEqualTo(cashBefore - 400);
    }

    @Test
    void transferMovesMoneyAndRecordsBothSides() {
        UUID ana = openAccountWith(10_000);
        UUID ben = openAccount("Ben", "USD");

        Reply reply = transfer(ana, ben, 2_500);

        assertThat(reply.status()).isEqualTo(201);
        assertThat(balance(ana)).isEqualTo(7_500);
        assertThat(balance(ben)).isEqualTo(2_500);

        JsonNode debit = reply.json().at("/postings/0");
        assertThat(debit.get("accountId").asString()).isEqualTo(ana.toString());
        assertThat(debit.get("direction").asString()).isEqualTo("DEBIT");
        assertThat(debit.get("balanceAfter").asLong()).isEqualTo(7_500);

        JsonNode credit = reply.json().at("/postings/1");
        assertThat(credit.get("accountId").asString()).isEqualTo(ben.toString());
        assertThat(credit.get("direction").asString()).isEqualTo("CREDIT");
        assertThat(credit.get("balanceAfter").asLong()).isEqualTo(2_500);

        assertThat(get("/entries/" + reply.id()).json()).isEqualTo(reply.json());
    }

    @Test
    void refusesToOverdrawAndWritesNothing() {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccount("Ben", "USD");

        Reply reply = transfer(ana, ben, 1_001);

        assertThat(reply.status()).isEqualTo(422);
        assertThat(reply.reason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(balance(ana)).isEqualTo(1_000);
        assertThat(get("/accounts/" + ben + "/statement").json().get("lines").isEmpty()).isTrue();
    }

    @Test
    void refusesToMixCurrencies() {
        UUID dollars = openAccountWith(1_000);
        UUID euros = openAccount("Eva", "EUR");

        assertThat(transfer(dollars, euros, 100).reason()).isEqualTo("CURRENCY_MISMATCH");
        assertThat(balance(dollars)).isEqualTo(1_000);
    }

    @Test
    void refusesAccountsThatCannotTakePart() {
        UUID ana = openAccountWith(1_000);

        assertThat(transfer(ana, UUID.randomUUID(), 1).status()).as("unknown account").isEqualTo(404);
        assertThat(transfer(ana, ana, 1).reason()).as("paying yourself").isEqualTo("INVALID_ACCOUNTS");
        assertThat(transfer(USD_CASH, ana, 1).reason()).as("taking from cash").isEqualTo("INVALID_ACCOUNTS");
        assertThat(deposit(USD_CASH, 1).reason()).as("paying into cash").isEqualTo("INVALID_ACCOUNTS");
        assertThat(post("/accounts", newKey(), Map.of("name", "Yuki", "currency", "JPY")).reason())
                .isEqualTo("CURRENCY_NOT_SUPPORTED");
    }

    /** 10.50 matters most: without accept-float-as-int: false, Jackson would quietly deposit 10 cents. */
    @ParameterizedTest
    @ValueSource(strings = {"10.50", "0", "-5", "100000000001", "\"ten\"", "null"})
    void refusesAmountsThatAreNotWholePositiveCents(String amount) {
        UUID ana = openAccount("Ana", "USD");

        Reply reply = post("/deposits", newKey(),
                "{\"accountId\": \"" + ana + "\", \"amount\": " + amount + ", \"currency\": \"USD\"}");

        assertThat(reply.status()).isEqualTo(400);
        assertThat(balance(ana)).isZero();
    }

    @Test
    void aReversalPutsTheMoneyBackOnce() {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccount("Ben", "USD");
        UUID payment = transfer(ana, ben, 300).id();

        Reply reversal = reverse(payment);

        assertThat(reversal.status()).isEqualTo(201);
        assertThat(reversal.json().get("reversesEntryId").asString()).isEqualTo(payment.toString());
        assertThat(balance(ana)).isEqualTo(1_000);
        assertThat(balance(ben)).isZero();

        assertThat(reverse(payment).reason()).as("a second reversal").isEqualTo("NOT_REVERSIBLE");
        assertThat(reverse(reversal.id()).reason()).as("reversing the reversal").isEqualTo("NOT_REVERSIBLE");
        assertThat(reverse(UUID.randomUUID()).status()).as("an unknown entry").isEqualTo(404);
    }

    @Test
    void aStatementIsPagedNewestFirst() {
        UUID ana = openAccount("Ana", "USD");
        for (long amount : List.of(100, 200, 300, 400, 500)) {
            deposit(ana, amount);
        }

        List<Long> amounts = new ArrayList<>();
        String path = "/accounts/" + ana + "/statement?limit=2";
        JsonNode page = get(path).json();
        while (true) {
            page.get("lines").forEach(line -> amounts.add(line.get("amount").asLong()));
            if (page.get("next").isNull()) {
                break;
            }
            page = get(path + "&before=" + page.get("next").asLong()).json();
        }

        assertThat(amounts).containsExactly(500L, 400L, 300L, 200L, 100L);
    }
}
