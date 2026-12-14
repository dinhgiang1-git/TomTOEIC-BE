CREATE SCHEMA IF NOT EXISTS dictionary;
CREATE TABLE dictionary.entries(
 id vocabulary.ulid PRIMARY KEY,headword varchar(160) NOT NULL,headword_lower varchar(160) NOT NULL,
 ipa_us varchar(250),ipa_uk varchar(250),part_of_speech varchar(100) NOT NULL DEFAULT '',meaning_vi varchar(250) NOT NULL CHECK(length(trim(meaning_vi))>0),
 example_en varchar(2000),example_vi varchar(2000),source_name varchar(120) NOT NULL,source_url text NOT NULL,license varchar(160) NOT NULL,source_checksum varchar(64) NOT NULL,
 UNIQUE(source_name,headword_lower,part_of_speech));
CREATE INDEX dictionary_headword_idx ON dictionary.entries(headword_lower text_pattern_ops);
CREATE INDEX dictionary_public_term_idx ON vocabulary.words(lower(trim(term)) text_pattern_ops);
-- Required for bounded reverse substring queries; operator needs extension-create permission when applying V30.
CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;
CREATE INDEX dictionary_meaning_trgm_idx ON dictionary.entries USING gin(lower(meaning_vi) public.gin_trgm_ops);
CREATE INDEX dictionary_public_meaning_trgm_idx ON vocabulary.words USING gin(lower(meaning_vi) public.gin_trgm_ops);
CREATE TABLE dictionary.translation_cache(cache_key varchar(64) PRIMARY KEY,scope_hash varchar(64) NOT NULL,result_json jsonb NOT NULL,created_at timestamptz NOT NULL DEFAULT now(),expires_at timestamptz NOT NULL);
CREATE INDEX dictionary_cache_scope_idx ON dictionary.translation_cache(scope_hash,created_at);
CREATE INDEX dictionary_cache_expiry_idx ON dictionary.translation_cache(expires_at);
CREATE TABLE dictionary.ai_quota(identity_hash varchar(64) NOT NULL,quota_day date NOT NULL,minute_epoch bigint NOT NULL,minute_used integer NOT NULL,daily_used integer NOT NULL,PRIMARY KEY(identity_hash,quota_day));
CREATE TABLE dictionary.save_receipts(user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,request_id varchar(36) NOT NULL,source varchar(10) NOT NULL CHECK(source IN ('tomtoeic','dict')),entry_id vocabulary.ulid NOT NULL,notebook_id vocabulary.ulid NOT NULL REFERENCES vocabulary.notebooks(id) ON DELETE CASCADE,word_id vocabulary.ulid NOT NULL REFERENCES vocabulary.words(id),created_at timestamptz NOT NULL DEFAULT now(),PRIMARY KEY(user_id,request_id));
CREATE INDEX dictionary_saved_entry_idx ON dictionary.save_receipts(user_id,source,entry_id,notebook_id);
