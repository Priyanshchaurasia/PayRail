-- Reconciliation runs belong to a merchant: each merchant reconciles its own settlements.
ALTER TABLE reconciliation_runs ADD COLUMN merchant_id UUID REFERENCES merchants(id);
CREATE INDEX idx_recon_runs_merchant ON reconciliation_runs (merchant_id, created_at DESC);

-- When a payment was captured (succeeded). Settlement files are grouped by this date.
ALTER TABLE payments ADD COLUMN captured_at TIMESTAMPTZ;
CREATE INDEX idx_payments_merchant_captured ON payments (merchant_id, captured_at);
