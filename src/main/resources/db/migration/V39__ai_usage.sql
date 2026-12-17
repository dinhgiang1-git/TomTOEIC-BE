CREATE TABLE IF NOT EXISTS billing.order_policy (
 order_id varchar(26) PRIMARY KEY REFERENCES billing.orders(id) ON DELETE CASCADE,
 version integer NOT NULL, plan_code varchar(32) NOT NULL,
 duration_days integer NOT NULL, tier varchar(16) NOT NULL, daily_limit integer NOT NULL
);
CREATE TABLE IF NOT EXISTS billing.ai_usage (
 id varchar(36) PRIMARY KEY, user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 feature varchar(24) NOT NULL, bucket varchar(12) NOT NULL,
 request_hash varchar(64) NOT NULL, state varchar(12) NOT NULL,
 started_at timestamp with time zone NOT NULL, expires_at timestamp with time zone NOT NULL,
 period_key varchar(64) NOT NULL, over_preview boolean NOT NULL,
 CHECK (state IN ('HELD','USED','RELEASED'))
);
CREATE INDEX IF NOT EXISTS ai_usage_user_time ON billing.ai_usage(user_id,bucket,started_at);
CREATE INDEX IF NOT EXISTS ai_usage_request ON billing.ai_usage(user_id,request_hash,started_at);
