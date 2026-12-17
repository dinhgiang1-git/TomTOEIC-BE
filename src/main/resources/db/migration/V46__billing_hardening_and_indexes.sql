-- Billing hardening: DB order code sequence, webhook audit trail, multi-wallet debit tracking, and missing indexes.
-- Note: billing.orders(provider_order_code) is already uniquely indexed via the UNIQUE constraint in V17.

CREATE SEQUENCE IF NOT EXISTS billing.order_code_seq
    START WITH 1000000000000
    INCREMENT BY 1;

CREATE TABLE IF NOT EXISTS billing.webhook_events (
    id varchar(26) PRIMARY KEY,
    provider varchar(24) NOT NULL,
    order_code varchar(64),
    status varchar(32) NOT NULL,
    payload_json text NOT NULL,
    error_note text,
    received_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS webhook_events_order_code_idx
    ON billing.webhook_events(order_code, received_at DESC);

CREATE INDEX IF NOT EXISTS webhook_events_status_received_idx
    ON billing.webhook_events(status, received_at DESC);

CREATE TABLE IF NOT EXISTS billing.ai_usage_wallet_debits (
    usage_id varchar(36) NOT NULL REFERENCES billing.ai_usage(id) ON DELETE CASCADE,
    wallet_id varchar(26) NOT NULL REFERENCES billing.ai_credit_wallets(id) ON DELETE CASCADE,
    points integer NOT NULL CHECK (points > 0),
    PRIMARY KEY (usage_id, wallet_id)
);

CREATE INDEX IF NOT EXISTS orders_paid_at_idx
    ON billing.orders(paid_at);

CREATE INDEX IF NOT EXISTS orders_credit_from_order_idx
    ON billing.orders(credit_from_order_id);

CREATE INDEX IF NOT EXISTS gift_passes_redeemed_by_idx
    ON billing.gift_passes(redeemed_by_user_id);

CREATE INDEX IF NOT EXISTS ai_usage_held_expires_idx
    ON billing.ai_usage(state, expires_at);
