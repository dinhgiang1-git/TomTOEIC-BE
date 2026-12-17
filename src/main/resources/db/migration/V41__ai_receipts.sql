CREATE TABLE IF NOT EXISTS billing.ai_receipts (
 user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 feature varchar(24) NOT NULL, request_id varchar(64) NOT NULL, request_hash varchar(64) NOT NULL,
 result_id varchar(26) NOT NULL, PRIMARY KEY(user_id,feature,request_id)
);
