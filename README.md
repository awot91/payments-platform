# Payments platform

[![build](https://github.com/awot91/payments-platform/actions/workflows/build.yml/badge.svg)](https://github.com/awot91/payments-platform/actions/workflows/build.yml)

A small payments system in Java 25 and Spring Boot 4. The first service is a **double-entry ledger**: an API that moves money between accounts and stays correct when requests are retried, arrive at the same moment, or fail half way.

## What it guarantees

| Guarantee | How | Test that proves it |
| --- | --- | --- |
| A retried request never pays twice | The idempotency key, the money and the stored reply are saved in one transaction | `fiftyCopiesAtOnceMoveMoneyOnce` |
| An account never goes below zero | Both accounts are locked before their balances are read | `anAccountCannotBeOverdrawnByParallelTransfers` |
| Accounts paying each other never deadlock | Locks are always taken in account-id order | `oppositeTransfersDoNotDeadlock` |
| Money is never created or lost | Every entry has equal debits and credits, and Postgres checks again at commit | `moneyIsNeitherCreatedNorLost`, `anUnbalancedEntryCannotBeCommitted` |
| History is never rewritten | Postgres rejects updates and deletes; mistakes are corrected with a reversal | `historyCannotBeEditedOrDeleted` |

## Run it

You need Docker. This builds the service and starts it with Postgres:

```
docker compose up --build --wait
```

Then take the guided tour, which makes a payment, retries it, overdraws an account and reverses the payment:

```
./demo.ps1
```

`demo.ps1` runs in PowerShell on any system. Add `-ShowJson` to see every reply in full. To try the API by hand:

```bash
curl -X POST http://localhost:8080/v1/accounts \
  -H "Content-Type: application/json" -H "Idempotency-Key: open-ana" \
  -d '{"name": "Ana", "currency": "USD"}'
```

To run the tests you need Java 25 and Docker, because they use a real Postgres:

```
./mvnw verify        # Windows: .\mvnw.cmd verify
```

## How a transfer works

```mermaid
sequenceDiagram
    participant C as Client
    participant L as Ledger API
    participant P as Postgres
    C->>L: POST /v1/transfers, Idempotency-Key: k1
    L->>P: BEGIN
    L->>P: claim k1 (INSERT ... ON CONFLICT DO NOTHING)
    alt first time k1 is seen
        L->>P: lock both accounts in id order (SELECT ... FOR UPDATE)
        L->>P: insert the entry, its debit and its credit
        L->>P: update both balances
        L->>P: store the reply under k1
    else k1 was used before
        L->>P: read the stored reply
    end
    L->>P: COMMIT (Postgres checks that debits equal credits)
    L-->>C: 201 with the journal entry
```

If anything fails before the commit, all of it rolls back, including the key, so the client can safely send the same request again.

## API

Amounts are whole numbers of minor units: `2500` is $25.00. Every `POST` needs an `Idempotency-Key` header.

| Request | What it does |
| --- | --- |
| `POST /v1/accounts` | Opens a customer account in USD or EUR |
| `GET /v1/accounts/{id}` | Shows an account and its balance |
| `GET /v1/accounts/{id}/statement` | Lists its history, newest first, in pages |
| `POST /v1/deposits` | Brings money in from outside |
| `POST /v1/withdrawals` | Pays money out |
| `POST /v1/transfers` | Moves money between two customers |
| `GET /v1/entries/{id}` | Shows one journal entry with its debit and credit |
| `POST /v1/entries/{id}/reversal` | Undoes an entry by posting its mirror image |
| `GET /v1/trial-balance` | Checks that the books balance |

Errors follow RFC 9457 and carry a machine-readable `reason`, for example `422` with `INSUFFICIENT_FUNDS`. A `503` means the ledger was busy and nothing changed.

## Design choices

- **Plain SQL through `JdbcClient`, not JPA.** Correctness here depends on exactly which rows are locked and when, so the SQL should be visible.
- **The balance is stored, not added up on every read.** It is updated in the same transaction as the postings, and the trial balance verifies that the two agree.
- **The money code refuses to run without a transaction** (`Propagation.MANDATORY`), so it cannot be called in a way that saves half of the work.
- **Refusals are stored like successes.** Otherwise a delayed duplicate could succeed after the customer was told the payment failed.
- **The database enforces the rules too.** Constraints and triggers still hold if a bug, or a person with a SQL console, goes around the application.

## Load test

```
docker compose run --rm load
```

This sends random transfers between 100 accounts for 30 seconds, prints throughput and latency, and checks that the books still balance.

## What it does not do yet

- No authentication. It is meant to sit behind a gateway, and idempotency keys would then be scoped to each client.
- Every deposit and withdrawal locks the same cash account, so those run one at a time per currency. Transfers between customers do not have this limit.
- Idempotency keys are kept forever. A real deployment would delete old ones on a schedule.
- No holds, fees or currency conversion.

Next: a reconciliation service, a fraud alert service fed by Kafka, and an AI assistant with read-only access to the ledger.

## How it was built

I used an AI coding assistant to help build this project.
