package io.github.awot91.ledger.journal;

import java.util.Currency;
import java.util.UUID;

import io.github.awot91.ledger.account.AccountRepository;
import io.github.awot91.ledger.error.LedgerException;
import io.github.awot91.ledger.error.LedgerException.Reason;
import io.github.awot91.ledger.idempotency.IdempotentRequests;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
class PaymentController {

    /** One billion dollars in cents. A typo should be caught here, long before a balance could overflow. */
    private static final long MAX_AMOUNT = 100_000_000_000L;

    record CashRequest(@NotNull UUID accountId,
                       @Positive @Max(MAX_AMOUNT) long amount,
                       @NotNull Currency currency,
                       @Size(max = 200) String description) {
    }

    record TransferRequest(@NotNull UUID fromAccountId,
                           @NotNull UUID toAccountId,
                           @Positive @Max(MAX_AMOUNT) long amount,
                           @NotNull Currency currency,
                           @Size(max = 200) String description) {
    }

    private final LedgerService ledger;
    private final JournalRepository journal;
    private final AccountRepository accounts;
    private final IdempotentRequests requests;

    PaymentController(LedgerService ledger, JournalRepository journal, AccountRepository accounts,
                      IdempotentRequests requests) {
        this.ledger = ledger;
        this.journal = journal;
        this.accounts = accounts;
        this.requests = requests;
    }

    @PostMapping("/deposits")
    ResponseEntity<String> deposit(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
                                   @Valid @RequestBody CashRequest request) {
        return requests.runOnce(key, "deposit", request, () -> ledger.deposit(
                request.accountId(), request.amount(), request.currency(), request.description()))
                .toResponseEntity();
    }

    @PostMapping("/withdrawals")
    ResponseEntity<String> withdraw(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
                                    @Valid @RequestBody CashRequest request) {
        return requests.runOnce(key, "withdrawal", request, () -> ledger.withdraw(
                request.accountId(), request.amount(), request.currency(), request.description()))
                .toResponseEntity();
    }

    @PostMapping("/transfers")
    ResponseEntity<String> transfer(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
                                    @Valid @RequestBody TransferRequest request) {
        return requests.runOnce(key, "transfer", request, () -> ledger.transfer(
                request.fromAccountId(), request.toAccountId(), request.amount(), request.currency(),
                request.description()))
                .toResponseEntity();
    }

    @PostMapping("/entries/{id}/reversal")
    ResponseEntity<String> reverse(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
                                   @PathVariable UUID id) {
        return requests.runOnce(key, "reversal", id, () -> ledger.reverse(id))
                .toResponseEntity();
    }

    @GetMapping("/entries/{id}")
    JournalEntry entry(@PathVariable UUID id) {
        return journal.find(id)
                .orElseThrow(() -> new LedgerException(Reason.ENTRY_NOT_FOUND, "No entry " + id));
    }

    @GetMapping("/accounts/{id}/statement")
    Statement statement(@PathVariable UUID id,
                        @RequestParam(defaultValue = "" + Long.MAX_VALUE) long before,
                        @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        accounts.find(id).orElseThrow(() -> new LedgerException(Reason.ACCOUNT_NOT_FOUND, "No account " + id));
        return journal.statement(id, before, limit);
    }

    @GetMapping("/trial-balance")
    TrialBalance trialBalance() {
        return journal.trialBalance();
    }
}
