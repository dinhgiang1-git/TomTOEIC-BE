ALTER TABLE leaderboard.awards DROP CONSTRAINT awards_kind_check;
ALTER TABLE leaderboard.awards ADD CONSTRAINT awards_kind_check CHECK(kind IN ('GRAMMAR','VOCABULARY','VIDEO','EXAM','SPEAKING','WRITING','GRAMMAR_BOSS'));

CREATE TABLE grammar.boss_attempts (
 id grammar.ulid PRIMARY KEY, user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 request_id varchar(36) NOT NULL, request_hash varchar(64) NOT NULL, UNIQUE(user_id,request_id),
 scope_type varchar(20) NOT NULL CHECK(scope_type IN ('LESSON','BOOK','WEAK_PATTERNS')),
 scope_id varchar(150) NOT NULL, mode varchar(16) NOT NULL, quiz_version varchar(64) NOT NULL,
 correct_count integer NOT NULL CHECK(correct_count>=0),total_count integer NOT NULL CHECK(total_count>0 AND total_count>=correct_count),
 passed boolean NOT NULL,duration_ms integer CHECK(duration_ms BETWEEN 0 AND 7200000),
 pattern_breakdown jsonb NOT NULL,item_results jsonb NOT NULL,created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX grammar_boss_attempts_user_scope ON grammar.boss_attempts(user_id,scope_type,scope_id,created_at DESC);
CREATE TABLE grammar.user_pattern_mastery (
 user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 pattern_id grammar.ulid NOT NULL REFERENCES grammar.patterns(id) ON DELETE CASCADE,
 correct_total integer NOT NULL CHECK(correct_total>=0),attempt_total integer NOT NULL CHECK(attempt_total>=correct_total),
 last_correct boolean NOT NULL,weak_score smallint NOT NULL CHECK(weak_score BETWEEN 0 AND 100),
 last_tested_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(user_id,pattern_id)
);
CREATE INDEX grammar_user_pattern_weak ON grammar.user_pattern_mastery(user_id,weak_score DESC,last_tested_at);
