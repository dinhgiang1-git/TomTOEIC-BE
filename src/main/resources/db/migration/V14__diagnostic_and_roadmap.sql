CREATE SCHEMA assessment;
CREATE TABLE assessment.diagnostic_questions (
 id vocabulary.ulid PRIMARY KEY,source_key varchar(120) NOT NULL UNIQUE,
 part smallint NOT NULL CHECK(part BETWEEN 1 AND 7),skill_tag varchar(64) NOT NULL,difficulty numeric(4,2) NOT NULL CHECK(difficulty BETWEEN -3 AND 3),
 prompt text NOT NULL,passage text,audio_url varchar(500),image_url varchar(500),options jsonb NOT NULL,correct_key varchar(4) NOT NULL,explanation_vi text NOT NULL,
 active boolean NOT NULL DEFAULT false,source_url varchar(1000),rights_note varchar(2000),media_reviewed boolean NOT NULL DEFAULT false,
 version bigint NOT NULL DEFAULT 0,content_hash varchar(64) NOT NULL,archived_at timestamptz,
 created_at timestamptz NOT NULL DEFAULT now(),updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX diagnostic_question_pool_idx ON assessment.diagnostic_questions(active,part);
CREATE TABLE assessment.diagnostic_attempts (
 id vocabulary.ulid PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 target_score smallint NOT NULL CHECK(target_score BETWEEN 300 AND 990),target_days smallint NOT NULL CHECK(target_days BETWEEN 14 AND 365),daily_minutes smallint NOT NULL CHECK(daily_minutes BETWEEN 10 AND 180),
 status varchar(16) NOT NULL CHECK(status IN ('IN_PROGRESS','COMPLETED','EXPIRED')),
 estimated_listening smallint,estimated_reading smallint,estimated_total smallint,
 request_id varchar(36) NOT NULL,request_hash varchar(64) NOT NULL,revision bigint NOT NULL DEFAULT 0,
 draft_answers jsonb NOT NULL DEFAULT '[]'::jsonb,last_save_request varchar(36),last_save_hash varchar(64),last_save_response jsonb,
 submit_hash varchar(64),result_payload jsonb,started_at timestamptz NOT NULL,expires_at timestamptz NOT NULL,completed_at timestamptz,
 UNIQUE(user_id,request_id)
);
CREATE INDEX diagnostic_attempts_user_idx ON assessment.diagnostic_attempts(user_id,started_at DESC);
CREATE TABLE assessment.diagnostic_attempt_questions (
 id vocabulary.ulid PRIMARY KEY,attempt_id vocabulary.ulid NOT NULL REFERENCES assessment.diagnostic_attempts(id) ON DELETE CASCADE,
 question_id vocabulary.ulid NOT NULL REFERENCES assessment.diagnostic_questions(id),position smallint NOT NULL,question_snapshot jsonb NOT NULL,
 UNIQUE(attempt_id,question_id),UNIQUE(attempt_id,position)
);
CREATE TABLE assessment.diagnostic_answers (
 id vocabulary.ulid PRIMARY KEY,attempt_id vocabulary.ulid NOT NULL REFERENCES assessment.diagnostic_attempts(id) ON DELETE CASCADE,
 question_id vocabulary.ulid NOT NULL REFERENCES assessment.diagnostic_questions(id),selected_key varchar(4) NOT NULL,is_correct boolean NOT NULL,
 duration_ms integer CHECK(duration_ms IS NULL OR duration_ms BETWEEN 0 AND 3600000),answered_at timestamptz NOT NULL,
 UNIQUE(attempt_id,question_id)
);
CREATE TABLE assessment.study_plans (
 id vocabulary.ulid PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),diagnostic_attempt_id vocabulary.ulid UNIQUE REFERENCES assessment.diagnostic_attempts(id),
 current_score smallint NOT NULL,target_score smallint NOT NULL,target_days smallint NOT NULL,daily_minutes smallint NOT NULL,
 weak_skills jsonb NOT NULL DEFAULT '[]'::jsonb,active boolean NOT NULL DEFAULT true,
 created_at timestamptz NOT NULL DEFAULT now(),updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX study_plans_one_active_per_user_idx ON assessment.study_plans(user_id) WHERE active=true;
CREATE TABLE assessment.daily_tasks (
 id vocabulary.ulid PRIMARY KEY,plan_id vocabulary.ulid NOT NULL REFERENCES assessment.study_plans(id) ON DELETE CASCADE,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 task_date date NOT NULL,position smallint NOT NULL,task_type varchar(24) NOT NULL CHECK(task_type IN ('VOCAB_FSRS','VOCAB_UNIT','GRAMMAR_LESSON','LISTENING_VIDEO','MINI_TEST')),
 title varchar(200) NOT NULL,target_ref varchar(160) NOT NULL,estimated_minutes smallint NOT NULL,completed_at timestamptz,
 UNIQUE(plan_id,task_date,position)
);
