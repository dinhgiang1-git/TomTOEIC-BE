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

CREATE SCHEMA IF NOT EXISTS support;
CREATE TABLE IF NOT EXISTS support.messages (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 sender varchar(12) NOT NULL CHECK(sender IN ('learner','support')),body varchar(2000) NOT NULL DEFAULT '',
 image text,client_request_id varchar(36),request_hash varchar(64),created_at timestamp with time zone NOT NULL DEFAULT now(),
 CHECK(length(trim(body))>0 OR image IS NOT NULL),UNIQUE(user_id,sender,client_request_id)
);
CREATE INDEX IF NOT EXISTS support_messages_timeline_idx ON support.messages(user_id,created_at DESC,id DESC);

CREATE SCHEMA IF NOT EXISTS analytics;
CREATE TABLE IF NOT EXISTS analytics.learning_events (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 event_type varchar(40) NOT NULL CHECK(event_type IN ('VOCAB_REVIEW','GRAMMAR_GRADE','LISTENING_CHECK','DIAGNOSTIC_ANSWER','EXAM_ANSWER','EXAM_COMPLETE')),
 domain varchar(24) NOT NULL CHECK(domain IN ('VOCABULARY','GRAMMAR','LISTENING','DIAGNOSTIC','EXAM')),
 content_id varchar(64) NOT NULL,skill_tag varchar(64),is_correct boolean,score_value numeric(6,2),
 duration_ms integer CHECK(duration_ms IS NULL OR duration_ms BETWEEN 0 AND 3600000),payload text NOT NULL DEFAULT '{}',
 occurred_at timestamp with time zone NOT NULL DEFAULT now(),
 CHECK((event_type='VOCAB_REVIEW' AND domain='VOCABULARY') OR (event_type='GRAMMAR_GRADE' AND domain='GRAMMAR') OR
 (event_type='LISTENING_CHECK' AND domain='LISTENING') OR (event_type='DIAGNOSTIC_ANSWER' AND domain='DIAGNOSTIC') OR
 (event_type IN ('EXAM_ANSWER','EXAM_COMPLETE') AND domain='EXAM'))
);
CREATE INDEX IF NOT EXISTS learning_events_user_time_idx ON analytics.learning_events(user_id,occurred_at DESC);
CREATE INDEX IF NOT EXISTS learning_events_user_domain_idx ON analytics.learning_events(user_id,domain,occurred_at DESC);
CREATE INDEX IF NOT EXISTS learning_events_skill_idx ON analytics.learning_events(user_id,skill_tag);

-- FSRS test DDL loads after vocabulary-api-test.sql through application-test.yml.

-- assessment-test.sql initializes V14-compatible H2 tables/indexes after vocabulary.
