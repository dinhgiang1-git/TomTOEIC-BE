CREATE SCHEMA exam;
CREATE TABLE exam.tests (
 id vocabulary.ulid PRIMARY KEY,slug varchar(120) NOT NULL UNIQUE,title varchar(200) NOT NULL,
 test_type varchar(16) NOT NULL CHECK(test_type IN ('MINI_TEST','FULL_TEST','PART_DRILL')),
 duration_minutes smallint NOT NULL CHECK(duration_minutes BETWEEN 5 AND 150),is_premium boolean NOT NULL DEFAULT false,published boolean NOT NULL DEFAULT false,
 source_url varchar(1000),rights_note varchar(2000),media_reviewed boolean NOT NULL DEFAULT false,version bigint NOT NULL DEFAULT 0,
 content_version varchar(64) NOT NULL,archived_at timestamptz,created_at timestamptz NOT NULL DEFAULT now(),updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE exam.question_groups (
 id vocabulary.ulid PRIMARY KEY,test_id vocabulary.ulid NOT NULL REFERENCES exam.tests(id),content_version varchar(64) NOT NULL,
 source_key varchar(120) NOT NULL,part smallint NOT NULL CHECK(part BETWEEN 1 AND 7),position integer NOT NULL CHECK(position BETWEEN 0 AND 199),
 instructions text,passage text,audio_url varchar(500),image_url varchar(500),transcript text,
 UNIQUE(test_id,content_version,source_key),UNIQUE(test_id,content_version,part,position)
);
CREATE TABLE exam.questions (
 id vocabulary.ulid PRIMARY KEY,group_id vocabulary.ulid NOT NULL REFERENCES exam.question_groups(id),
 question_number smallint NOT NULL CHECK(question_number BETWEEN 1 AND 200),skill_tag varchar(64) NOT NULL,prompt text NOT NULL,options jsonb NOT NULL,correct_key varchar(4) NOT NULL,explanation_vi text NOT NULL,
 UNIQUE(group_id,question_number)
);
CREATE TABLE exam.attempts (
 id vocabulary.ulid PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),test_id vocabulary.ulid NOT NULL REFERENCES exam.tests(id),
 status varchar(16) NOT NULL CHECK(status IN ('IN_PROGRESS','SUBMITTED','EXPIRED')),content_snapshot jsonb NOT NULL,
 request_id varchar(36) NOT NULL,revision bigint NOT NULL DEFAULT 0,draft_answers jsonb NOT NULL DEFAULT '[]'::jsonb,last_save_request varchar(36),last_save_hash varchar(64),submit_hash varchar(64),result_payload jsonb,
 started_at timestamptz NOT NULL,expires_at timestamptz NOT NULL,submitted_at timestamptz,
 listening_correct smallint,reading_correct smallint,listening_score smallint,reading_score smallint,total_score smallint,
 UNIQUE(user_id,request_id)
);
CREATE INDEX exam_attempts_user_idx ON exam.attempts(user_id,started_at DESC);
CREATE TABLE exam.answers (
 id vocabulary.ulid PRIMARY KEY,attempt_id vocabulary.ulid NOT NULL REFERENCES exam.attempts(id) ON DELETE CASCADE,question_id vocabulary.ulid NOT NULL REFERENCES exam.questions(id),
 selected_key varchar(4),is_correct boolean NOT NULL,flagged boolean NOT NULL DEFAULT false,updated_at timestamptz NOT NULL DEFAULT now(),UNIQUE(attempt_id,question_id)
);
ALTER TABLE leaderboard.awards DROP CONSTRAINT awards_kind_check;
ALTER TABLE leaderboard.awards ADD CONSTRAINT awards_kind_check CHECK(kind IN ('GRAMMAR','VOCABULARY','VIDEO','EXAM'));
