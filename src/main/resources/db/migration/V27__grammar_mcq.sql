CREATE TABLE grammar.mcq_questions (
 id grammar.ulid PRIMARY KEY, pattern_id grammar.ulid NOT NULL REFERENCES grammar.patterns(id) ON DELETE CASCADE,
 example_id grammar.ulid NOT NULL REFERENCES grammar.examples(id) ON DELETE CASCADE,
 source_sentence text NOT NULL, document text NOT NULL, revision bigint NOT NULL DEFAULT 0 CHECK(revision>=0),
 published boolean NOT NULL DEFAULT false, reviewer_id grammar.ulid, updated_at timestamptz NOT NULL DEFAULT now(), CHECK(NOT published OR reviewer_id IS NOT NULL)
);
CREATE INDEX grammar_mcq_pattern ON grammar.mcq_questions(pattern_id,published,id);
