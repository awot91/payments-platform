package io.github.awot91.ledger;

import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.awot91.ledger.account.AccountRepository;
import io.github.awot91.ledger.idempotency.IdempotentRequests;
import io.github.awot91.ledger.journal.LedgerService;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryTest extends LedgerApiTest {

    private static final Currency USD = Currency.getInstance("USD");

    @Autowired
    private IdempotentRequests requests;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void aRetryGetsTheSameAnswerAndMovesNothing() {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccount("Ben", "USD");
        String key = newKey();

        Reply first = transfer(key, ana, ben, 100);
        Reply second = transfer(key, ana, ben, 100);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.status()).isEqualTo(first.status()).isEqualTo(201);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(balance(ana)).isEqualTo(900);
    }

    @Test
    void fiftyCopiesAtOnceMoveMoneyOnce() throws Exception {
        UUID ana = openAccountWith(100_000);
        UUID ben = openAccount("Ben", "USD");
        String key = newKey();

        List<Reply> replies = allAtOnce(50, i -> transfer(key, ana, ben, 100));

        assertThat(balance(ana)).isEqualTo(99_900);
        assertThat(balance(ben)).isEqualTo(100);
        assertThat(replies).extracting(Reply::status).containsOnly(201);
        assertThat(replies.stream().map(Reply::body).distinct()).hasSize(1);
        assertThat(replies.stream().filter(reply -> !reply.replayed())).hasSize(1);
    }

    @Test
    void aKeyCannotBeReusedForADifferentRequest() {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccount("Ben", "USD");
        String key = newKey();
        transfer(key, ana, ben, 100);

        Reply reply = transfer(key, ana, ben, 101);

        assertThat(reply.status()).isEqualTo(422);
        assertThat(reply.reason()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(balance(ana)).isEqualTo(900);
    }

    /** Otherwise a delayed duplicate could pay after the customer was told the payment had failed. */
    @Test
    void aRefusalIsRememberedToo() {
        UUID ana = openAccount("Ana", "USD");
        UUID ben = openAccount("Ben", "USD");
        String key = newKey();
        assertThat(transfer(key, ana, ben, 100).status()).isEqualTo(422);
        deposit(ana, 1_000);

        Reply late = transfer(key, ana, ben, 100);

        assertThat(late.status()).isEqualTo(422);
        assertThat(late.replayed()).isTrue();
        assertThat(balance(ana)).isEqualTo(1_000);
    }

    @Test
    void aCrashBeforeCommitLeavesNoTrace() {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccount("Ben", "USD");
        String key = newKey();

        assertThatThrownBy(() -> requests.runOnce(key, "transfer", "the same request", () -> {
            ledger.transfer(ana, ben, 100, USD, null);
            throw new IllegalStateException("power cut");
        })).hasMessage("power cut");
        assertThat(balance(ana)).as("after the crash").isEqualTo(1_000);

        requests.runOnce(key, "transfer", "the same request", () -> ledger.transfer(ana, ben, 100, USD, null));
        assertThat(balance(ana)).as("after the retry").isEqualTo(900);
    }

    @Test
    void givingUpOnABusyAccountIsSafeToRetry() throws Exception {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccount("Ben", "USD");
        String key = newKey();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        try (ExecutorService somebodyElse = Executors.newVirtualThreadPerTaskExecutor()) {
            somebodyElse.submit(() -> transaction.execute(status -> {
                accounts.lock(ana, ben);
                locked.countDown();
                return awaitQuietly(release);
            }));
            locked.await();
            try {
                Reply busy = transfer(key, ana, ben, 100); // takes 3 seconds: the lock_timeout in application.yaml
                assertThat(busy.status()).isEqualTo(503);
                assertThat(busy.retryAfter()).isEqualTo("1");
            } finally {
                release.countDown();
            }
        }

        assertThat(transfer(key, ana, ben, 100).status()).isEqualTo(201);
        assertThat(balance(ana)).isEqualTo(900);
    }

    @Test
    void moneyCannotMoveOutsideATransaction() {
        UUID ana = openAccount("Ana", "USD");

        assertThatThrownBy(() -> ledger.deposit(ana, 100, USD, null))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(balance(ana)).isZero();
    }

    @Test
    void everyWriteNeedsAnIdempotencyKey() {
        UUID ana = openAccount("Ana", "USD");
        Map<String, Object> request = Map.of("accountId", ana, "amount", 100, "currency", "USD");

        assertThat(postWithoutKey("/deposits", request).status()).isEqualTo(400);
        assertThat(post("/deposits", " ", request).status()).as("a blank key").isEqualTo(400);
        assertThat(balance(ana)).isZero();
    }

    private static boolean awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
