-- Smart routing: which acquiring bank processed each payment, and every attempt we made.
ALTER TABLE payments ADD COLUMN acquirer VARCHAR(16);

CREATE TABLE payment_attempts (
    id           UUID PRIMARY KEY,
    payment_id   UUID         NOT NULL REFERENCES payments(id),
    merchant_id  UUID         NOT NULL REFERENCES merchants(id),
    acquirer     VARCHAR(16)  NOT NULL,
    outcome      VARCHAR(16)  NOT NULL CHECK (outcome IN ('APPROVED','DECLINED','TECHNICAL_ERROR')),
    error        VARCHAR(255),
    latency_ms   INTEGER      NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_attempts_payment ON payment_attempts (payment_id);
CREATE INDEX idx_attempts_merchant_time ON payment_attempts (merchant_id, created_at);
