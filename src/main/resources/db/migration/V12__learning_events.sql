CREATE SCHEMA analytics;
CREATE TABLE analytics.learning_events (
 id vocabulary.ulid PRIMARY KEY,
 user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 event_type varchar(40) NOT NULL CHECK(event_type IN ('VOCAB_REVIEW','GRAMMAR_GRADE','LISTENING_CHECK','DIAGNOSTIC_ANSWER','EXAM_ANSWER','EXAM_COMPLETE')),
 domain varchar(24) NOT NULL CHECK(domain IN ('VOCABULARY','GRAMMAR','LISTENING','DIAGNOSTIC','EXAM')),
 content_id varchar(64) NOT NULL,skill_tag varchar(64),is_correct boolean,score_value numeric(6,2),
 duration_ms integer CHECK(duration_ms IS NULL OR duration_ms BETWEEN 0 AND 3600000),
 payload jsonb NOT NULL DEFAULT '{}'::jsonb,occurred_at timestamptz NOT NULL DEFAULT now(),
 CHECK((event_type='VOCAB_REVIEW' AND domain='VOCABULARY') OR (event_type='GRAMMAR_GRADE' AND domain='GRAMMAR') OR
       (event_type='LISTENING_CHECK' AND domain='LISTENING') OR (event_type='DIAGNOSTIC_ANSWER' AND domain='DIAGNOSTIC') OR
       (event_type IN ('EXAM_ANSWER','EXAM_COMPLETE') AND domain='EXAM'))
);
CREATE INDEX learning_events_user_time_idx ON analytics.learning_events(user_id,occurred_at DESC);
CREATE INDEX learning_events_user_domain_idx ON analytics.learning_events(user_id,domain,occurred_at DESC);
CREATE INDEX learning_events_skill_idx ON analytics.learning_events(user_id,skill_tag) WHERE skill_tag IS NOT NULL;
