-- Phase 1 & 2: Weighted AI Credits v3, Sprint 7D Pass, AI Top-up Wallets, Daily Unlock Pass, and Upgrade Credit tracking.

ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS plan_type varchar(16) NOT NULL DEFAULT 'SUBSCRIPTION';
ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS credit_amount integer NOT NULL DEFAULT 0;

INSERT INTO billing.plans
    (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active, plan_type, credit_amount)
SELECT 'PREMIUM_SPRINT_7D', 'Premium Nước rút 7 ngày', '7-Day Sprint Pass',
       'Mở trọn kho bài và 420 điểm AI trong 7 ngày. Trừ thẳng 19.000đ khi nâng lên Quý hoặc Năm trong 7 ngày.',
       'Unlock the full library and 420 AI credits for 7 days. 19,000 VND credited toward Quarterly or Yearly within 7 days.',
       19000, 7, 'INTENSIVE', 60, 0, true, 'SUBSCRIPTION', 0
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'PREMIUM_SPRINT_7D');

INSERT INTO billing.plans
    (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active, plan_type, credit_amount)
SELECT 'AI_TOPUP_500', 'Nạp +500 Điểm AI', '+500 AI Credits',
       'Thêm 500 điểm AI dùng trong 90 ngày, chỉ trừ sau khi dùng hết quỹ ngày hoặc quỹ kỳ.',
       'Add 500 AI credits valid for 90 days, consumed only after your daily or period allowance.',
       29000, 90, 'PRO', 1, 10, true, 'TOPUP', 500
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'AI_TOPUP_500');

INSERT INTO billing.plans
    (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active, plan_type, credit_amount)
SELECT 'AI_TOPUP_1500', 'Nạp +1.500 Điểm AI', '+1,500 AI Credits',
       'Thêm 1.500 điểm AI dùng trong 90 ngày (tiết kiệm 21%), chỉ trừ sau khi dùng hết quỹ ngày hoặc quỹ kỳ.',
       'Add 1,500 AI credits valid for 90 days (save 21%), consumed only after your daily or period allowance.',
       69000, 90, 'PRO', 1, 11, true, 'TOPUP', 1500
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'AI_TOPUP_1500');

ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS points integer NOT NULL DEFAULT 1;
ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS wallet_id varchar(26);

ALTER TABLE billing.orders ADD COLUMN IF NOT EXISTS discount_vnd integer NOT NULL DEFAULT 0;
ALTER TABLE billing.orders ADD COLUMN IF NOT EXISTS credit_from_order_id varchar(26);

CREATE TABLE IF NOT EXISTS billing.ai_credit_wallets (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    order_id varchar(26) UNIQUE REFERENCES billing.orders(id),
    source varchar(24) NOT NULL DEFAULT 'TOPUP',
    initial_points integer NOT NULL CHECK (initial_points > 0),
    remaining_points integer NOT NULL CHECK (remaining_points >= 0),
    expires_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS ai_credit_wallets_user_exp
    ON billing.ai_credit_wallets(user_id, expires_at);

CREATE TABLE IF NOT EXISTS billing.daily_pass_redemptions (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    pass_day date NOT NULL,
    kind varchar(20) NOT NULL,
    content_id varchar(26) NOT NULL,
    unlocked_until timestamp with time zone NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS daily_pass_user_day
    ON billing.daily_pass_redemptions(user_id, pass_day);
