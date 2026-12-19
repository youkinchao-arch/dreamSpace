-- Preserve ambiguous non-idempotent checkout attempts for webhook/manual reconciliation.
ALTER TABLE payment_orders ADD COLUMN IF NOT EXISTS checkout_uncertain boolean NOT NULL DEFAULT false;
