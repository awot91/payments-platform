package io.github.awot91.ledger;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyTest extends LedgerApiTest {

    @AfterEach
    void theBooksStillBalance() {
        assertBooksBalance();
    }

    @Test
    void anAccountCannotBeOverdrawnByParallelTransfers() throws Exception {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccount("Ben", "USD");

        // Fifty payments of 100, but only enough money for ten.
        List<Reply> replies = allAtOnce(50, i -> transfer(ana, ben, 100));

        assertThat(count(replies, 201)).isEqualTo(10);
        assertThat(count(replies, 422)).isEqualTo(40);
        assertThat(balance(ana)).isZero();
        assertThat(balance(ben)).isEqualTo(1_000);
    }

    @Test
    void oppositeTransfersDoNotDeadlock() throws Exception {
        UUID ana = openAccountWith(100_000);
        UUID ben = openAccountWith(100_000);

        List<Reply> replies = allAtOnce(200, i -> i % 2 == 0 ? transfer(ana, ben, 100) : transfer(ben, ana, 100));

        assertThat(count(replies, 201)).isEqualTo(200);
        assertThat(balance(ana)).isEqualTo(100_000);
        assertThat(balance(ben)).isEqualTo(100_000);
    }

    @Test
    void moneyIsNeitherCreatedNorLost() throws Exception {
        record Payment(UUID from, UUID to, long amount) {
        }
        List<UUID> people = Stream.generate(() -> openAccountWith(5_000)).limit(5).toList();
        Random random = new Random(42); // a fixed seed, so a failure can be reproduced
        List<Payment> payments = IntStream.range(0, 400).mapToObj(i -> {
            int from = random.nextInt(5);
            int to = (from + 1 + random.nextInt(4)) % 5;
            return new Payment(people.get(from), people.get(to), 1 + random.nextInt(3_000));
        }).toList();

        List<Reply> replies = allAtOnce(payments.size(), i -> {
            Payment payment = payments.get(i);
            return transfer(payment.from(), payment.to(), payment.amount());
        });

        assertThat(count(replies, 201) + count(replies, 422)).as("paid or refused, never an error").isEqualTo(400);
        assertThat(count(replies, 201)).isPositive();
        assertThat(people.stream().mapToLong(this::balance).sum()).isEqualTo(25_000);
    }

    @Test
    void onlyOneOfTwentySimultaneousReversalsWins() throws Exception {
        UUID ana = openAccountWith(1_000);
        UUID ben = openAccountWith(1_000);
        UUID payment = transfer(ana, ben, 100).id();

        List<Reply> replies = allAtOnce(20, i -> reverse(payment));

        assertThat(count(replies, 201)).isEqualTo(1);
        assertThat(count(replies, 422)).isEqualTo(19);
        assertThat(balance(ana)).isEqualTo(1_000);
        assertThat(balance(ben)).isEqualTo(1_000);
    }
}
