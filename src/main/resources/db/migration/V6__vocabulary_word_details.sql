ALTER TABLE vocabulary.words ADD COLUMN reading varchar(250);
ALTER TABLE vocabulary.words ADD COLUMN image_url text;

CREATE TABLE vocabulary.word_additional_meanings (
    id vocabulary.ulid PRIMARY KEY,
    word_id vocabulary.ulid NOT NULL REFERENCES vocabulary.words(id),
    part_of_speech varchar(100),
    meaning_vi text NOT NULL CHECK (length(btrim(meaning_vi)) > 0),
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    UNIQUE (word_id, sort_order)
);

ALTER TABLE vocabulary.word_audio DROP CONSTRAINT word_audio_locale_check;
ALTER TABLE vocabulary.word_audio ADD CONSTRAINT word_audio_locale_check CHECK (locale IN ('en-US','en-GB','und'));
ALTER TABLE vocabulary.word_audio ADD COLUMN waveform jsonb CHECK (waveform IS NULL OR jsonb_typeof(waveform)='array');
ALTER TABLE vocabulary.word_audio ADD COLUMN source_field varchar(40);

ALTER TABLE vocabulary.unit_words ADD COLUMN import_source_id vocabulary.ulid REFERENCES vocabulary.import_sources(id);
CREATE INDEX unit_words_import_idx ON vocabulary.unit_words(import_source_id, unit_id);
