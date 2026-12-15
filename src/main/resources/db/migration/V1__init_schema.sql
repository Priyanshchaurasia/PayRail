-- PayRail initial schema
-- All money is stored as BIGINT in the smallest currency unit (paise for INR).
-- Never use FLOAT/DOUBLE for money: 0.1 + 0.2 != 0.3 in floating point.

-- ---------------------------------------------------------------------------
-- Merchants: businesses that accept payments through PayRail
-- ---------------------------------------------------------------------------
CREATE TABLE merchants (
    id              UUID PRIMARY KEY,
    name            VARCHAR(120)  NOT NULL,
    email           VARCHAR(255)  NOT NULL UNIQUE,
    password_hash   VARCHAR(100)  NOT NULL,          -- BCrypt hash, never the raw password
    api_key_prefix  VARCHAR(16)   NOT NULL UNIQUE,   -- first chars of the key, shown in the dashboard
    api_key_hash    VARCHAR(100)  NOT NULL,          -- SHA-256 of the full secret key
    webhook_url     VARCHAR(500),
    webhook_secret  VARCHAR(100)  NOT NULL,          -- used to sign webhook payloads (HMAC-SHA256)
    fee_bps         INTEGER       NOT NULL DEFAULT 200 CHECK (fee_bps BETWEEN 0 AND 10000), -- 200 bps = 2%
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------------
-- Payments: one row per payment attempt a merchant creates
-- Status flow: CREATED -> PROCESSING -> SUCCEEDED | FAILED
--              SUCCEEDED -> PARTIALLY_REFUNDED -> REFUNDED
-- ---------------------------------------------------------------------------
CREATE TABLE payments (
    id               UUID PRIMARY KEY,
    merchant_id      UUID         NOT NULL REFERENCES merchants(id),
    amount           BIGINT       NOT NULL CHECK (amount > 0),
    currency         CHAR(3)      NOT NULL DEFAULT 'INR',
    status           VARCHAR(24)  NOT NULL,
    method           VARCHAR(16),                    -- CARD | UPI | NETBANKING, set at checkout
    description      VARCHAR(255),
    customer_email   VARCHAR(255),
    fee_amount       BIGINT       NOT NULL DEFAULT 0 CHECK (fee_amount >= 0),
    refunded_amount  BIGINT       NOT NULL DEFAULT 0 CHECK (refunded_amount >= 0),
    failure_reason   VARCHAR(255),
    bank_reference   VARCHAR(64)  UNIQUE,            -- id the (mock) bank gives us; used in reconciliation
    version          BIGINT       NOT NULL DEFAULT 0, -- optimistic locking
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT payments_status_chk CHECK (status IN
        ('CREATED','PROCESSING','SUCCEEDED','FAILED','PARTIALLY_REFUNDED','REFUNDED')),
    CONSTRAINT payments_refund_le_amount CHECK (refunded_amount <= amount)
);
CREATE INDEX idx_payments_merchant_created ON payments (merchant_id, created_at DESC);
CREATE INDEX idx_payments_status ON payments (status);

-- ---------------------------------------------------------------------------
-- Refunds
-- ---------------------------------------------------------------------------
CREATE TABLE refunds (
    id          UUID PRIMARY KEY,
    payment_id  UUID         NOT NULL REFERENCES payments(id),
    amount      BIGINT       NOT NULL CHECK (amount > 0),
    status      VARCHAR(16)  NOT NULL CHECK (status IN ('PENDING','SUCCEEDED','FAILED')),
    reason      VARCHAR(255),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_refunds_payment ON refunds (payment_id);

-- ---------------------------------------------------------------------------
-- Double-entry ledger
--   ledger_accounts      : buckets of money (platform bank, merchant payable, fees...)
--   ledger_transactions  : one business event (a payment captured, a refund...)
--   ledger_entries       : the debit/credit lines of a transaction.
-- Rule: for every transaction, SUM(debits) = SUM(credits). Money never appears
-- or disappears, it only moves between accounts.
-- ---------------------------------------------------------------------------
CREATE TABLE ledger_accounts (
    id           UUID PRIMARY KEY,
    code         VARCHAR(64)  NOT NULL UNIQUE,  -- e.g. PLATFORM_BANK, PLATFORM_FEES, MERCHANT_PAYABLE:<merchantId>
    type         VARCHAR(16)  NOT NULL CHECK (type IN ('ASSET','LIABILITY','REVENUE','EXPENSE')),
    merchant_id  UUID REFERENCES merchants(id),
    currency     CHAR(3)      NOT NULL DEFAULT 'INR',
    balance      BIGINT       NOT NULL DEFAULT 0, -- cached; always recomputable from entries
    version      BIGINT       NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE ledger_transactions (
    id              UUID PRIMARY KEY,
    reference_type  VARCHAR(24)  NOT NULL,  -- PAYMENT | REFUND | SETTLEMENT
    reference_id    UUID         NOT NULL,
    description     VARCHAR(255),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (reference_type, reference_id)   -- a business event is posted at most once
);

CREATE TABLE ledger_entries (
    id              UUID PRIMARY KEY,
    transaction_id  UUID         NOT NULL REFERENCES ledger_transactions(id),
    account_id      UUID         NOT NULL REFERENCES ledger_accounts(id),
    direction       VARCHAR(6)   NOT NULL CHECK (direction IN ('DEBIT','CREDIT')),
    amount          BIGINT       NOT NULL CHECK (amount > 0),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_ledger_entries_account ON ledger_entries (account_id);
CREATE INDEX idx_ledger_entries_txn ON ledger_entries (transaction_id);

-- System accounts that exist from day one
INSERT INTO ledger_accounts (id, code, type) VALUES
    ('00000000-0000-0000-0000-000000000001', 'PLATFORM_BANK', 'ASSET'),
    ('00000000-0000-0000-0000-000000000002', 'PLATFORM_FEES', 'REVENUE');

-- ---------------------------------------------------------------------------
-- Idempotency: the merchant sends an Idempotency-Key header; if the same key
-- comes again we return the stored response instead of charging twice.
-- ---------------------------------------------------------------------------
CREATE TABLE idempotency_keys (
    merchant_id      UUID          NOT NULL REFERENCES merchants(id),
    idem_key         VARCHAR(100)  NOT NULL,
    request_hash     VARCHAR(64)   NOT NULL,  -- SHA-256 of the request body; same key + different body = error
    status           VARCHAR(16)   NOT NULL CHECK (status IN ('IN_PROGRESS','COMPLETED')),
    response_code    INTEGER,
    response_body    TEXT,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (merchant_id, idem_key)
);

-- ---------------------------------------------------------------------------
-- Webhooks: an outbox of events to deliver to the merchant, retried with backoff
-- ---------------------------------------------------------------------------
CREATE TABLE webhook_events (
    id               UUID PRIMARY KEY,
    merchant_id      UUID          NOT NULL REFERENCES merchants(id),
    event_type       VARCHAR(40)   NOT NULL,  -- payment.succeeded, payment.failed, refund.succeeded
    payload          JSONB         NOT NULL,
    status           VARCHAR(16)   NOT NULL CHECK (status IN ('PENDING','DELIVERED','FAILED')),
    attempts         INTEGER       NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_error       VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    delivered_at     TIMESTAMPTZ
);
CREATE INDEX idx_webhook_due ON webhook_events (status, next_attempt_at);

-- ---------------------------------------------------------------------------
-- Reconciliation: compare our ledger with the bank's settlement file
-- ---------------------------------------------------------------------------
CREATE TABLE reconciliation_runs (
    id                 UUID PRIMARY KEY,
    settlement_date    DATE          NOT NULL,
    file_name          VARCHAR(255)  NOT NULL,
    total_records      INTEGER       NOT NULL DEFAULT 0,
    matched_count      INTEGER       NOT NULL DEFAULT 0,
    mismatched_count   INTEGER       NOT NULL DEFAULT 0,
    status             VARCHAR(16)   NOT NULL CHECK (status IN ('RUNNING','COMPLETED','FAILED')),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE reconciliation_items (
    id               UUID PRIMARY KEY,
    run_id           UUID          NOT NULL REFERENCES reconciliation_runs(id),
    bank_reference   VARCHAR(64),
    payment_id       UUID REFERENCES payments(id),
    bank_amount      BIGINT,
    ledger_amount    BIGINT,
    result           VARCHAR(24)   NOT NULL CHECK (result IN
        ('MATCHED','AMOUNT_MISMATCH','MISSING_IN_LEDGER','MISSING_IN_BANK')),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_recon_items_run ON reconciliation_items (run_id, result);
