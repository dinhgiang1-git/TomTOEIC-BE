CREATE TABLE vocabulary.word_learning_state (
    id vocabulary.ulid PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    unit_id vocabulary.ulid NOT NULL,
    word_id vocabulary.ulid NOT NULL,
    known boolean NOT NULL DEFAULT false,
    flagged boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(user_id, unit_id, word_id),
    FOREIGN KEY(unit_id,word_id) REFERENCES vocabulary.unit_words(unit_id,word_id) ON DELETE CASCADE
);
CREATE INDEX word_learning_user_flags_idx ON vocabulary.word_learning_state(user_id,flagged,updated_at DESC);
