-- Additive Studio storage. Imported grammar source and learner state are untouched.
ALTER TABLE grammar.mcq_questions ALTER COLUMN example_id DROP NOT NULL;
ALTER TABLE grammar.mcq_questions ADD COLUMN exercise_id grammar.ulid REFERENCES grammar.exercises(id) ON DELETE CASCADE;
ALTER TABLE grammar.mcq_questions ADD COLUMN source_key varchar(120);
ALTER TABLE grammar.mcq_questions ADD COLUMN origin varchar(20) NOT NULL DEFAULT 'manual' CHECK(origin IN ('manual','pack'));
ALTER TABLE grammar.mcq_questions ADD COLUMN difficulty smallint NOT NULL DEFAULT 2 CHECK(difficulty BETWEEN 1 AND 3);
ALTER TABLE grammar.mcq_questions ADD COLUMN pack_validated boolean NOT NULL DEFAULT false;
ALTER TABLE grammar.mcq_questions DROP CONSTRAINT mcq_questions_check;
ALTER TABLE grammar.mcq_questions ADD CONSTRAINT mcq_publish_review CHECK(NOT published OR reviewer_id IS NOT NULL OR (origin='pack' AND pack_validated));
ALTER TABLE grammar.mcq_questions ADD CONSTRAINT mcq_source_kind CHECK((example_id IS NULL) <> (exercise_id IS NULL));
CREATE UNIQUE INDEX grammar_mcq_source_key ON grammar.mcq_questions(pattern_id,source_key) WHERE source_key IS NOT NULL;
CREATE TABLE grammar.pattern_blueprints (
 pattern_id grammar.ulid PRIMARY KEY REFERENCES grammar.patterns(id) ON DELETE CASCADE,
 source_key varchar(120) NOT NULL, blueprint jsonb NOT NULL, source_sha256 varchar(64) NOT NULL,
 origin varchar(20) NOT NULL CHECK(origin IN ('manual','pack')), verified boolean NOT NULL DEFAULT false,
 published boolean NOT NULL DEFAULT false, revision bigint NOT NULL DEFAULT 0 CHECK(revision>=0), updated_at timestamptz NOT NULL DEFAULT now(),
 CHECK(NOT published OR verified)
);
CREATE TABLE grammar.error_spot_questions (
 id grammar.ulid PRIMARY KEY, pattern_id grammar.ulid NOT NULL REFERENCES grammar.patterns(id) ON DELETE CASCADE,
 example_id grammar.ulid REFERENCES grammar.examples(id) ON DELETE CASCADE, exercise_id grammar.ulid REFERENCES grammar.exercises(id) ON DELETE CASCADE,
 source_key varchar(120) NOT NULL,source_sentence text NOT NULL, document text NOT NULL, source_sha256 varchar(64) NOT NULL,
 origin varchar(20) NOT NULL CHECK(origin IN ('manual','pack')), difficulty smallint NOT NULL DEFAULT 2 CHECK(difficulty BETWEEN 1 AND 3),
 verified boolean NOT NULL DEFAULT false,published boolean NOT NULL DEFAULT false,revision bigint NOT NULL DEFAULT 0 CHECK(revision>=0), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(pattern_id,source_key),CHECK((example_id IS NULL) <> (exercise_id IS NULL)),CHECK(NOT published OR verified)
);
CREATE INDEX grammar_error_pattern ON grammar.error_spot_questions(pattern_id,published,id);
CREATE TABLE grammar.lesson_boss_blueprints (
 lesson_id grammar.ulid PRIMARY KEY REFERENCES grammar.lessons(id) ON DELETE CASCADE,
 document text NOT NULL,source_sha256 varchar(64) NOT NULL,revision bigint NOT NULL DEFAULT 0 CHECK(revision>=0),updated_at timestamptz NOT NULL DEFAULT now()
);
