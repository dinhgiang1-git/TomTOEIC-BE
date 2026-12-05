CREATE SCHEMA vocabulary;

CREATE DOMAIN vocabulary.ulid AS varchar(26)
    CHECK (VALUE ~ '^[0-7][0-9A-HJKMNP-TV-Z]{25}$');

CREATE TABLE vocabulary.import_sources (
    id vocabulary.ulid PRIMARY KEY,
    source_name varchar(100) NOT NULL UNIQUE,
    file_name text NOT NULL,
    sha256 varchar(64) NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    snapshot jsonb NOT NULL,
    imported_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE vocabulary.collections (
    id vocabulary.ulid PRIMARY KEY,
    code varchar(30) NOT NULL UNIQUE CHECK (code = upper(code)),
    title varchar(200) NOT NULL CHECK (length(btrim(title)) > 0),
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE vocabulary.books (
    id vocabulary.ulid PRIMARY KEY,
    collection_id vocabulary.ulid NOT NULL REFERENCES vocabulary.collections(id),
    slug varchar(150) NOT NULL UNIQUE,
    title varchar(250) NOT NULL CHECK (length(btrim(title)) > 0),
    subtitle text,
    description text,
    level_code varchar(2) NOT NULL CHECK (level_code IN ('A1','A2','B1','B2','C1','C2')),
    cover_url text,
    premium boolean NOT NULL DEFAULT false,
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    source_position integer,
    source_unit_count integer CHECK (source_unit_count >= 0),
    source_item_count integer CHECK (source_item_count >= 0),
    source_id varchar(150),
    import_source_id vocabulary.ulid REFERENCES vocabulary.import_sources(id),
    source_updated_at timestamptz,
    free_unit_id vocabulary.ulid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (import_source_id, source_id)
);
CREATE INDEX books_collection_order_idx ON vocabulary.books(collection_id, sort_order, id);

CREATE TABLE vocabulary.units (
    id vocabulary.ulid PRIMARY KEY,
    book_id vocabulary.ulid NOT NULL REFERENCES vocabulary.books(id),
    slug varchar(150) NOT NULL,
    title varchar(250) NOT NULL CHECK (length(btrim(title)) > 0),
    cover_url text,
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    source_item_count integer CHECK (source_item_count >= 0),
    source_id varchar(150),
    source_updated_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (book_id, slug),
    UNIQUE (book_id, source_id),
    UNIQUE (book_id, id)
);
CREATE INDEX units_book_order_idx ON vocabulary.units(book_id, sort_order, id);
-- Prevent a book from pointing to a free unit belonging to another book.
ALTER TABLE vocabulary.books ADD CONSTRAINT books_free_unit_fk
    FOREIGN KEY (id, free_unit_id) REFERENCES vocabulary.units(book_id, id)
    DEFERRABLE INITIALLY DEFERRED;

-- Prepared for a future word-detail payload. The supplied catalog has no word rows.
-- Multiple rows may have the same term when meanings or parts of speech differ.
CREATE TABLE vocabulary.words (
    id vocabulary.ulid PRIMARY KEY,
    term varchar(250) NOT NULL CHECK (length(btrim(term)) > 0),
    part_of_speech varchar(100),
    ipa_us varchar(250),
    ipa_uk varchar(250),
    meaning_vi text NOT NULL CHECK (length(btrim(meaning_vi)) > 0),
    definition_en text,
    example_en text,
    example_vi text,
    note text,
    source_id varchar(150),
    import_source_id vocabulary.ulid REFERENCES vocabulary.import_sources(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (import_source_id, source_id)
);
CREATE INDEX words_term_idx ON vocabulary.words(lower(term));

CREATE TABLE vocabulary.unit_words (
    id vocabulary.ulid PRIMARY KEY,
    unit_id vocabulary.ulid NOT NULL REFERENCES vocabulary.units(id),
    word_id vocabulary.ulid NOT NULL REFERENCES vocabulary.words(id),
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (unit_id, word_id)
);
CREATE INDEX unit_words_order_idx ON vocabulary.unit_words(unit_id, sort_order, id);
CREATE INDEX unit_words_word_idx ON vocabulary.unit_words(word_id);

CREATE TABLE vocabulary.word_audio (
    id vocabulary.ulid PRIMARY KEY,
    word_id vocabulary.ulid NOT NULL REFERENCES vocabulary.words(id),
    audio_kind varchar(10) NOT NULL CHECK (audio_kind IN ('WORD','EXAMPLE')),
    locale varchar(5) NOT NULL CHECK (locale IN ('en-US','en-GB')),
    voice_gender varchar(10) NOT NULL CHECK (voice_gender IN ('MALE','FEMALE','UNKNOWN')),
    audio_url text NOT NULL CHECK (length(btrim(audio_url)) > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (word_id, audio_kind, locale, voice_gender)
);

CREATE TABLE vocabulary.notebooks (
    id vocabulary.ulid PRIMARY KEY,
    owner_user_id varchar(26) REFERENCES auth.users(id),
    title varchar(250) NOT NULL CHECK (length(btrim(title)) > 0),
    description text,
    visibility varchar(10) NOT NULL DEFAULT 'PRIVATE' CHECK (visibility IN ('PRIVATE','PUBLIC')),
    author_display_name varchar(250),
    source_id varchar(150),
    import_source_id vocabulary.ulid REFERENCES vocabulary.import_sources(id),
    source_item_count integer CHECK (source_item_count >= 0),
    source_shared_at timestamptz,
    source_updated_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    -- Imported public catalog entries have no local user ownership.
    CHECK (owner_user_id IS NOT NULL OR
        (visibility = 'PUBLIC' AND import_source_id IS NOT NULL AND source_id IS NOT NULL)),
    UNIQUE (import_source_id, source_id)
);
CREATE INDEX notebooks_owner_idx ON vocabulary.notebooks(owner_user_id, updated_at DESC);
CREATE INDEX notebooks_public_idx ON vocabulary.notebooks(source_shared_at DESC) WHERE visibility = 'PUBLIC';

CREATE TABLE vocabulary.notebook_words (
    id vocabulary.ulid PRIMARY KEY,
    notebook_id vocabulary.ulid NOT NULL REFERENCES vocabulary.notebooks(id),
    word_id vocabulary.ulid NOT NULL REFERENCES vocabulary.words(id),
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    personal_note text,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (notebook_id, word_id)
);
CREATE INDEX notebook_words_order_idx ON vocabulary.notebook_words(notebook_id, sort_order, id);
CREATE INDEX notebook_words_word_idx ON vocabulary.notebook_words(word_id);

-- Expected source counts and actually loaded content must never be confused.
CREATE VIEW vocabulary.book_catalog AS
SELECT b.id,b.slug,b.title,b.level_code,b.cover_url,b.premium,b.sort_order,
       c.code AS collection_code,b.source_unit_count,b.source_item_count,
       (SELECT count(*) FROM vocabulary.units u WHERE u.book_id=b.id) AS loaded_unit_count,
       (SELECT count(*) FROM vocabulary.unit_words uw JOIN vocabulary.units u ON u.id=uw.unit_id WHERE u.book_id=b.id) AS loaded_item_count
FROM vocabulary.books b JOIN vocabulary.collections c ON c.id=b.collection_id;
