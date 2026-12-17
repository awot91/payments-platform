package io.github.awot91.ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the whole application against a real Postgres and talks to it over HTTP, the way a client would. History cannot
 * be deleted, so every test opens fresh accounts instead of cleaning up.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgresContainer.class)
abstract class LedgerApiTest {

    static final UUID USD_CASH = UUID.fromString("00000000-0000-0000-0000-000000000840");

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    private RestTestClient http;

    record Reply(int status, String body, boolean replayed, String retryAfter) {

        JsonNode json() {
            return JSON.readTree(body);
        }

        UUID id() {
            return UUID.fromString(json().get("id").asString());
        }

        String reason() {
            return json().get("reason").asString();
        }
    }

    static String newKey() {
        return UUID.randomUUID().toString();
    }

    Reply post(String path, String key, Object body) {
        return reply(http.post().uri("/v1" + path)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .returnResult(String.class));
    }

    Reply postWithoutKey(String path, Object body) {
        return reply(http.post().uri("/v1" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .returnResult(String.class));
    }

    Reply get(String path) {
        return reply(http.get().uri("/v1" + path).exchange().returnResult(String.class));
    }

    private static Reply reply(EntityExchangeResult<String> result) {
        return new Reply(
                result.getStatus().value(),
                result.getResponseBody(),
                "true".equals(result.getResponseHeaders().getFirst("Idempotent-Replayed")),
                result.getResponseHeaders().getFirst("Retry-After"));
    }

    UUID openAccount(String name, String currency) {
        Reply reply = post("/accounts", newKey(), Map.of("name", name, "currency", currency));
        assertThat(reply.status()).isEqualTo(201);
        return reply.id();
    }

    /** Opens a dollar account that already holds this many cents. */
    UUID openAccountWith(long cents) {
        UUID account = openAccount("Customer", "USD");
        assertThat(deposit(account, cents).status()).isEqualTo(201);
        return account;
    }

    Reply deposit(UUID account, long amount) {
        return post("/deposits", newKey(), Map.of("accountId", account, "amount", amount, "currency", "USD"));
    }

    Reply transfer(UUID from, UUID to, long amount) {
        return transfer(newKey(), from, to, amount);
    }

    Reply transfer(String key, UUID from, UUID to, long amount) {
        return post("/transfers", key,
                Map.of("fromAccountId", from, "toAccountId", to, "amount", amount, "currency", "USD"));
    }

    Reply reverse(UUID entry) {
        return post("/entries/" + entry + "/reversal", newKey(), Map.of());
    }

    long balance(UUID account) {
        return get("/accounts/" + account).json().get("balance").asLong();
    }

    void assertBooksBalance() {
        JsonNode trialBalance = get("/trial-balance").json();
        assertThat(trialBalance.get("healthy").asBoolean()).as("trial balance %s", trialBalance).isTrue();
    }

    /** Makes every call at the same moment, each on its own thread, and returns all the replies. */
    static List<Reply> allAtOnce(int count, IntFunction<Reply> call) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Reply>> pending = IntStream.range(0, count)
                    .mapToObj(i -> threads.submit(() -> {
                        start.await();
                        return call.apply(i);
                    }))
                    .toList();
            start.countDown();

            List<Reply> replies = new ArrayList<>();
            for (Future<Reply> reply : pending) {
                replies.add(reply.get(60, TimeUnit.SECONDS));
            }
            return replies;
        }
    }

    static long count(List<Reply> replies, int status) {
        return replies.stream().filter(reply -> reply.status() == status).count();
    }
}
