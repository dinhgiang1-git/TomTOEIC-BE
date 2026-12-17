CREATE TABLE IF NOT EXISTS billing.premium_visits (
  user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  experiment varchar(32) NOT NULL,
  variant char(1) NOT NULL CHECK (variant IN ('A','B')),
  source varchar(24) NOT NULL,
  stub boolean NOT NULL,
  visited_at timestamp with time zone NOT NULL,
  PRIMARY KEY(user_id,experiment,stub)
);
