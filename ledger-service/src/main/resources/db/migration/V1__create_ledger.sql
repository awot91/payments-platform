-- The ledger: accounts, an append-only journal, and the remembered answers that make retries safe.
-- Every amount is a whole number of minor units (cents for USD), so nothing is ever rounded.

CREATE TABLE accounts (
    id         uuid        PRIMARY KEY,
    name       text        NOT NULL,
    type       text        NOT NULL CHECK (type IN ('ASSET', 'LIABILITY')),
    currency   text        NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    balance    bigint      NOT NULL DEFAULT 0 CHECK (balance >= 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

-- One account per currency stands for the real money held at the bank.
CREATE UNIQUE INDEX one_cash_account_per_currency ON accounts (currency) WHERE type = 'ASSET';

INSERT INTO accounts (id, name, type, currency) VALUES
    ('00000000-0000-0000-0000-000000000840', 'Cash at bank (USD)', 'ASSET', 'USD'),
    ('00000000-0000-0000-0000-000000000978', 'Cash at bank (EUR)', 'ASSET', 'EUR');

-- One row for each event that moved money.
CREATE TABLE journal_entries (
    id                uuid        PRIMARY KEY,
    type              text        NOT NULL CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER', 'REVERSAL')),
    currency          text        NOT NULL,
    description       text,
    reverses_entry_id uuid        UNIQUE REFERENCES journal_entries (id),
    created_at        timestamptz NOT NULL DEFAULT now(),
    CHECK ((type = 'REVERSAL') = (reverses_entry_id IS NOT NULL))
);

-- The lines of each entry: one debit and one credit for everything the service does today.
CREATE TABLE postings (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entry_id      uuid   NOT NULL REFERENCES journal_entries (id),
    account_id    uuid   NOT NULL REFERENCES accounts (id),
    direction     text   NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount        bigint NOT NULL CHECK (amount > 0),
    balance_after bigint NOT NULL CHECK (balance_after >= 0)
);

CREATE INDEX postings_by_account ON postings (account_id, id);
CREATE INDEX postings_by_entry ON postings (entry_id);

-- Rule 1: an entry must balance. The check waits until commit, because lines are inserted one at a time.
CREATE FUNCTION check_entry_balances() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    line_count    int;
    same_currency boolean;
    difference    bigint;
BEGIN
    SELECT count(*),
           bool_and(a.currency = e.currency),
           sum(CASE p.direction WHEN 'DEBIT' THEN p.amount ELSE -p.amount END)
      INTO line_count, same_currency, difference
      FROM postings p
      JOIN journal_entries e ON e.id = p.entry_id
      JOIN accounts a ON a.id = p.account_id
     WHERE p.entry_id = NEW.entry_id;

    IF line_count < 2 OR NOT same_currency OR difference <> 0 THEN
        RAISE EXCEPTION 'journal entry % does not balance', NEW.entry_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER entry_balances
    AFTER INSERT ON postings
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_entry_balances();

-- Rule 2: history is never edited. A mistake is corrected by posting a reversal.
CREATE FUNCTION reject_history_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER journal_entries_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON journal_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();

CREATE TRIGGER postings_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON postings
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();

-- The first answer given for each Idempotency-Key. Retries get this answer back instead of moving money again.
CREATE TABLE idempotency_keys (
    key             text        PRIMARY KEY,
    request_hash    text        NOT NULL,
    response_status int,
    response_body   text,
    created_at      timestamptz NOT NULL DEFAULT now()
);
