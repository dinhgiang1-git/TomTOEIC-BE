CREATE SCHEMA listening;
CREATE TABLE listening.progress (
    id vocabulary.ulid PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    lesson_id vocabulary.ulid NOT NULL REFERENCES vocabulary.units(id),
    content_version varchar(64) NOT NULL,
    revision bigint NOT NULL CHECK(revision>0),
    segment_id vocabulary.ulid NOT NULL,
    mode varchar(10) NOT NULL CHECK(mode IN ('listen','dictation','shadow')),
    completed boolean NOT NULL,
    request_id varchar(36) NOT NULL,
    request_hash varchar(64) NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(user_id,lesson_id)
);
