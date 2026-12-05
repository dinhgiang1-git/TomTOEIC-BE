CREATE SCHEMA IF NOT EXISTS auth;
CREATE TABLE IF NOT EXISTS auth.users (
  id varchar(26) PRIMARY KEY, email varchar(254) UNIQUE NOT NULL,
  display_name varchar(100) NOT NULL, password_hash varchar(255), deactivated_at timestamp with time zone,
  google_subject varchar(255) UNIQUE, avatar_url varchar(2048), created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
  role varchar(10) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN'))
);
CREATE TABLE IF NOT EXISTS auth.sessions (
  id varchar(26) PRIMARY KEY, user_id varchar(26) REFERENCES auth.users(id),
  refresh_hash varchar(64) UNIQUE NOT NULL,
  created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
  expires_at timestamp with time zone NOT NULL, revoked_at timestamp with time zone
);
