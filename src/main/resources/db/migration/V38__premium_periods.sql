-- Preserve historical order names, prices and entitlement terms for pending payments.
UPDATE billing.plans SET active = false
WHERE code IN ('PRO_MONTHLY','PRO_QUARTERLY','PRO_YEARLY','INTENSIVE_MONTHLY');

-- INTENSIVE is the existing Premium badge/access tier. Retain the 60-turn standard allowance.
INSERT INTO billing.plans
    (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
VALUES
    ('PREMIUM_MONTHLY', 'Premium Tháng', 'Premium Monthly', '30 ngày', '30 days', 59000, 30, 'INTENSIVE', 60, 1, true),
    ('PREMIUM_QUARTERLY', 'Premium Quý', 'Premium Quarterly', '90 ngày', '90 days', 149000, 90, 'INTENSIVE', 60, 2, true),
    ('PREMIUM_YEARLY', 'Premium Năm', 'Premium Yearly', '365 ngày', '365 days', 399000, 365, 'INTENSIVE', 60, 3, true);
