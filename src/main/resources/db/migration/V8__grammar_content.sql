CREATE SCHEMA grammar;
CREATE DOMAIN grammar.ulid AS varchar(26) CHECK(VALUE ~ '^[0-7][0-9A-HJKMNP-TV-Z]{25}$');
CREATE TABLE grammar.import_sources (
    id grammar.ulid PRIMARY KEY,source_name varchar(100) NOT NULL UNIQUE,imported_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE grammar.source_files (
    id grammar.ulid PRIMARY KEY,import_source_id grammar.ulid NOT NULL REFERENCES grammar.import_sources(id),
    file_name text NOT NULL,sha256 varchar(64) NOT NULL CHECK(sha256 ~ '^[0-9a-f]{64}$'),payload jsonb NOT NULL,
    UNIQUE(import_source_id,file_name)
);
CREATE TABLE grammar.books (
    id grammar.ulid PRIMARY KEY,import_source_id grammar.ulid NOT NULL REFERENCES grammar.import_sources(id),
    slug varchar(150) NOT NULL UNIQUE,title varchar(250) NOT NULL CHECK(length(btrim(title))>0),subtitle text,
    level_code varchar(2) NOT NULL CHECK(level_code IN ('A1','A2','B1','B2','C1','C2')),description text,
    position integer NOT NULL CHECK(position>=0),cover_url text,premium boolean NOT NULL,
    source_lesson_count integer NOT NULL CHECK(source_lesson_count>=0),free_lesson_slug varchar(150),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE grammar.lessons (
    id grammar.ulid PRIMARY KEY,book_id grammar.ulid NOT NULL REFERENCES grammar.books(id),
    slug varchar(150) NOT NULL,title_vi text NOT NULL CHECK(length(btrim(title_vi))>0),title_en text,
    topic_vi text,available boolean NOT NULL,position integer NOT NULL CHECK(position>=0),
    source_pattern_count integer NOT NULL CHECK(source_pattern_count>=0),updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(book_id,slug),UNIQUE(book_id,position)
);
CREATE TABLE grammar.patterns (
    id grammar.ulid PRIMARY KEY,lesson_id grammar.ulid NOT NULL REFERENCES grammar.lessons(id),
    source_id varchar(100) NOT NULL,slug varchar(150) NOT NULL,position integer NOT NULL CHECK(position>=0),
    structure text NOT NULL CHECK(length(btrim(structure))>0),short_meaning text NOT NULL,
    definition text NOT NULL,scope text,note text,details_loaded boolean NOT NULL,
    first_example_id grammar.ulid,updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(lesson_id,source_id),UNIQUE(lesson_id,slug),UNIQUE(lesson_id,position)
);
ALTER TABLE grammar.books ADD CONSTRAINT grammar_book_free_lesson_fk FOREIGN KEY(id,free_lesson_slug)
    REFERENCES grammar.lessons(book_id,slug) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE grammar.examples (
    id grammar.ulid PRIMARY KEY,pattern_id grammar.ulid NOT NULL REFERENCES grammar.patterns(id),
    source_id varchar(100) NOT NULL,position integer NOT NULL CHECK(position>=0),
    example_en text NOT NULL CHECK(length(btrim(example_en))>0),example_vi text NOT NULL,
    audio_url text,audio_url_female text,
    UNIQUE(pattern_id,source_id),UNIQUE(pattern_id,position),UNIQUE(pattern_id,id)
);
ALTER TABLE grammar.patterns ADD CONSTRAINT patterns_first_example_fk FOREIGN KEY(id,first_example_id)
    REFERENCES grammar.examples(pattern_id,id) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE grammar.exercises (
    id grammar.ulid PRIMARY KEY,pattern_id grammar.ulid NOT NULL REFERENCES grammar.patterns(id),
    source_id varchar(100) NOT NULL,direction varchar(8) NOT NULL CHECK(direction IN ('en_to_vi','vi_to_en')),
    position integer NOT NULL CHECK(position>=0),sentence_en text NOT NULL CHECK(length(btrim(sentence_en))>0),
    sentence_vi text NOT NULL CHECK(length(btrim(sentence_vi))>0),hint text,
    UNIQUE(pattern_id,source_id),UNIQUE(pattern_id,direction,position)
);
CREATE INDEX grammar_lessons_book_idx ON grammar.lessons(book_id,position);
CREATE INDEX grammar_patterns_lesson_idx ON grammar.patterns(lesson_id,position);
CREATE INDEX grammar_examples_pattern_idx ON grammar.examples(pattern_id,position);
CREATE INDEX grammar_exercises_pattern_idx ON grammar.exercises(pattern_id,direction,position);
CREATE VIEW grammar.book_catalog AS
SELECT b.*,
 (SELECT count(*) FROM grammar.lessons l WHERE l.book_id=b.id) AS loaded_lesson_count,
 (SELECT count(*) FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id WHERE l.book_id=b.id) AS loaded_pattern_count,
 (SELECT count(*) FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id WHERE l.book_id=b.id AND p.details_loaded) AS detailed_pattern_count
FROM grammar.books b;
