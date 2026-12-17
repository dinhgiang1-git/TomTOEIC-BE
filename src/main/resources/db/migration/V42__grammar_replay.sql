ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS verdict varchar(24);
ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS feedback text;
