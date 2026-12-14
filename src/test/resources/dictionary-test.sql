CREATE SCHEMA IF NOT EXISTS dictionary;
CREATE TABLE IF NOT EXISTS dictionary.entries(
 id varchar(26) PRIMARY KEY,headword varchar(160) NOT NULL,headword_lower varchar(160) NOT NULL,
 ipa_us varchar(250),ipa_uk varchar(250),part_of_speech varchar(100) NOT NULL DEFAULT '',meaning_vi varchar(250) NOT NULL CHECK(length(trim(meaning_vi))>0),
 example_en varchar(2000),example_vi varchar(2000),source_name varchar(120) NOT NULL,source_url text NOT NULL,license varchar(160) NOT NULL,source_checksum varchar(64) NOT NULL,
 UNIQUE(source_name,headword_lower,part_of_speech));
-- Required for bounded reverse substring queries; operator needs extension-create permission when applying V30.
CREATE TABLE IF NOT EXISTS dictionary.translation_cache(cache_key varchar(64) PRIMARY KEY,scope_hash varchar(64) NOT NULL,result_json jsonb NOT NULL,created_at timestamp with time zone NOT NULL DEFAULT now(),expires_at timestamp with time zone NOT NULL);
CREATE TABLE IF NOT EXISTS dictionary.ai_quota(identity_hash varchar(64) NOT NULL,quota_day date NOT NULL,minute_epoch bigint NOT NULL,minute_used integer NOT NULL,daily_used integer NOT NULL,PRIMARY KEY(identity_hash,quota_day));
CREATE TABLE IF NOT EXISTS dictionary.save_receipts(user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,request_id varchar(36) NOT NULL,source varchar(10) NOT NULL CHECK(source IN ('tomtoeic','dict')),entry_id varchar(26) NOT NULL,notebook_id varchar(26) NOT NULL REFERENCES vocabulary.notebooks(id) ON DELETE CASCADE,word_id varchar(26) NOT NULL REFERENCES vocabulary.words(id),created_at timestamp with time zone NOT NULL DEFAULT now(),PRIMARY KEY(user_id,request_id));