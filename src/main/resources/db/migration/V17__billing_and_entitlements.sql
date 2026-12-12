CREATE SCHEMA billing;

CREATE TABLE billing.plans (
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
    active boolean NOT NULL DEFAULT true
);

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active) VALUES
    ('PRO_MONTHLY', 'Pro Tháng', 'Pro Monthly', 'Mở khóa toàn bộ đề thi thử, lộ trình cá nhân và 60 lượt AI/ngày trong 30 ngày.', 'Unlock all mock exams, personalized roadmap, and 60 AI turns/day for 30 days.', 149000, 30, 'PRO', 60, 1, true),
    ('PRO_QUARTERLY', 'Pro Quý (3 tháng)', 'Pro Quarterly (3 months)', 'Tiết kiệm 22% cho lộ trình tăng điểm TOEIC 90 ngày với đầy đủ đề thi và AI.', 'Save 22% for a 90-day TOEIC score sprint with all mock exams and AI.', 349000, 90, 'PRO', 60, 2, true),
    ('PRO_YEARLY', 'Pro Năm', 'Pro Yearly', 'Lựa chọn tiết kiệm nhất — học toàn diện suốt 365 ngày với 60 lượt AI/ngày.', 'Best value — comprehensive TOEIC preparation for 365 days with 60 AI turns/day.', 990000, 365, 'PRO', 60, 3, true),
    ('INTENSIVE_MONTHLY', 'Intensive S&W AI Coach', 'Intensive S&W AI Coach', 'Toàn bộ quyền lợi Pro cộng thêm 200 lượt AI Speaking & Writing Coach mỗi ngày.', 'All Pro benefits plus 200 AI Speaking & Writing Coach turns every day.', 499000, 30, 'INTENSIVE', 200, 4, true);

CREATE TABLE billing.orders (
    id vocabulary.ulid PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    plan_code varchar(32) NOT NULL REFERENCES billing.plans(code),
    amount_vnd integer NOT NULL CHECK (amount_vnd >= 0),
    provider varchar(24) NOT NULL CHECK (provider IN ('PAYOS', 'SEPAY', 'MANUAL_ADMIN')),
    provider_order_code varchar(64) NOT NULL UNIQUE,
    checkout_url text,
    qr_code text,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'PAID', 'CANCELLED', 'EXPIRED')),
    paid_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL
);

CREATE INDEX orders_user_created_idx
    ON billing.orders(user_id, created_at DESC, id DESC);

CREATE INDEX orders_pending_expires_idx
    ON billing.orders(expires_at)
    WHERE status = 'PENDING';

CREATE TABLE billing.subscriptions (
    id vocabulary.ulid PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    order_id vocabulary.ulid UNIQUE REFERENCES billing.orders(id),
    tier varchar(16) NOT NULL CHECK (tier IN ('PRO', 'INTENSIVE')),
    ai_daily_limit integer NOT NULL CHECK (ai_daily_limit > 0),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at)
);

CREATE INDEX subscriptions_user_active_idx
    ON billing.subscriptions(user_id, ends_at DESC)
    WHERE status = 'ACTIVE';
