package io.github.awot91.ledger.account;

import java.util.Currency;
import java.util.UUID;

import io.github.awot91.ledger.error.LedgerException;
import io.github.awot91.ledger.error.LedgerException.Reason;
import io.github.awot91.ledger.idempotency.IdempotentRequests;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/accounts")
class AccountController {

    record OpenAccountRequest(@NotBlank @Size(max = 100) String name, @NotNull Currency currency) {
    }

    private final AccountRepository accounts;
    private final IdempotentRequests requests;

    AccountController(AccountRepository accounts, IdempotentRequests requests) {
        this.accounts = accounts;
        this.requests = requests;
    }

    @PostMapping
    ResponseEntity<String> open(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
                                @Valid @RequestBody OpenAccountRequest request) {
        return requests.runOnce(key, "open-account", request, () -> {
            accounts.cashAccount(request.currency()); // refuses a currency this ledger does not hold
            return accounts.open(request.name(), request.currency());
        }).toResponseEntity();
    }

    @GetMapping("/{id}")
    Account find(@PathVariable UUID id) {
        return accounts.find(id)
                .orElseThrow(() -> new LedgerException(Reason.ACCOUNT_NOT_FOUND, "No account " + id));
    }
}
