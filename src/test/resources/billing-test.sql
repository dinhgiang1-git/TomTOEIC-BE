CREATE SCHEMA IF NOT EXISTS billing;

CREATE TABLE IF NOT EXISTS billing.plans (
    code varchar(32) PRIMARY KEY,
    name_vi varchar(100) NOT NULL,
    name_en varchar(100) NOT NULL,
    description_vi varchar(300) NOT NULL DEFAULT '',
    description_en varchar(300) NOT NULL DEFAULT '',
    price_vnd integer NOT NULL CHECK (price_vnd > 0),
    duration_days integer NOT NULL CHECK (duration_days > 0),
    tier varchar(16) NOT NULL CHECK (tier IN ('PRO', 'INTENSIVE')),
    ai_daily_limit integer NOT NULL CHECK (ai_daily_limit > 0),
    sort_order integer NOT NULL DEFAULT 0,
    active boolean NOT NULL DEFAULT true,
    plan_type varchar(16) NOT NULL DEFAULT 'SUBSCRIPTION',
    credit_amount integer NOT NULL DEFAULT 0,
    seat_count integer NOT NULL DEFAULT 1,
    gift_pass_count integer NOT NULL DEFAULT 0
);

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'PRO_MONTHLY', 'Pro Tháng', 'Pro Monthly', 'Mở khóa toàn bộ đề thi thử, lộ trình cá nhân và 60 lượt AI/ngày trong 30 ngày.', 'Unlock all mock exams, personalized roadmap, and 60 AI turns/day for 30 days.', 149000, 30, 'PRO', 60, 1, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'PRO_MONTHLY');

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'PRO_QUARTERLY', 'Pro Quý (3 tháng)', 'Pro Quarterly (3 months)', 'Tiết kiệm 22% cho lộ trình tăng điểm TOEIC 90 ngày với đầy đủ đề thi và AI.', 'Save 22% for a 90-day TOEIC score sprint with all mock exams and AI.', 349000, 90, 'PRO', 60, 2, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'PRO_QUARTERLY');

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'PRO_YEARLY', 'Pro Năm', 'Pro Yearly', 'Lựa chọn tiết kiệm nhất — học toàn diện suốt 365 ngày với 60 lượt AI/ngày.', 'Best value — comprehensive TOEIC preparation for 365 days with 60 AI turns/day.', 990000, 365, 'PRO', 60, 3, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'PRO_YEARLY');

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'INTENSIVE_MONTHLY', 'Intensive S&W AI Coach', 'Intensive S&W AI Coach', 'Toàn bộ quyền lợi Pro cộng thêm 200 lượt AI Speaking & Writing Coach mỗi ngày.', 'All Pro benefits plus 200 AI Speaking & Writing Coach turns every day.', 499000, 30, 'INTENSIVE', 200, 4, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'INTENSIVE_MONTHLY');

CREATE TABLE IF NOT EXISTS billing.orders (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    plan_code varchar(32) NOT NULL REFERENCES billing.plans(code),
    amount_vnd integer NOT NULL CHECK (amount_vnd >= 0),
    provider varchar(24) NOT NULL CHECK (provider IN ('PAYOS', 'SEPAY', 'MANUAL_ADMIN')),
    provider_order_code varchar(64) NOT NULL UNIQUE,
    checkout_url text,
    qr_code text,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'PAID', 'CANCELLED', 'EXPIRED')),
    paid_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    expires_at timestamp with time zone NOT NULL,
    discount_vnd integer NOT NULL DEFAULT 0,
    credit_from_order_id varchar(26)
);

CREATE INDEX IF NOT EXISTS orders_user_created_idx
    ON billing.orders(user_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS orders_pending_expires_idx
    ON billing.orders(status, expires_at);

CREATE TABLE IF NOT EXISTS billing.subscriptions (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    order_id varchar(26) UNIQUE REFERENCES billing.orders(id),
    tier varchar(16) NOT NULL CHECK (tier IN ('PRO', 'INTENSIVE')),
    ai_daily_limit integer NOT NULL CHECK (ai_daily_limit > 0),
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at)
);

CREATE INDEX IF NOT EXISTS subscriptions_user_active_idx
    ON billing.subscriptions(user_id, status, ends_at DESC);

CREATE INDEX IF NOT EXISTS orders_paid_at_idx
    ON billing.orders(paid_at);

CREATE INDEX IF NOT EXISTS orders_credit_from_order_idx
    ON billing.orders(credit_from_order_id);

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
