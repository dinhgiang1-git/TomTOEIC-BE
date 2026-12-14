CREATE SCHEMA IF NOT EXISTS vocabulary;
CREATE TABLE IF NOT EXISTS vocabulary.collections(id varchar(26) PRIMARY KEY,code varchar(30),title varchar(200),sort_order int DEFAULT 0);
CREATE TABLE IF NOT EXISTS vocabulary.books(id varchar(26) PRIMARY KEY,collection_id varchar(26),slug varchar(150) UNIQUE,title varchar(250),level_code varchar(2),cover_url text,premium boolean DEFAULT false,sort_order int DEFAULT 0,source_unit_count int,source_item_count int);
CREATE TABLE IF NOT EXISTS vocabulary.units(id varchar(26) PRIMARY KEY,book_id varchar(26),slug varchar(150),title varchar(250),cover_url text,sort_order int DEFAULT 0,source_item_count int);
CREATE TABLE IF NOT EXISTS vocabulary.words(id varchar(26) PRIMARY KEY,term varchar(250),part_of_speech varchar(100),reading varchar(250),ipa_us varchar(250),ipa_uk varchar(250),meaning_vi text,example_en text,example_vi text,image_url text);
CREATE TABLE IF NOT EXISTS vocabulary.unit_words(id varchar(26) PRIMARY KEY,unit_id varchar(26),word_id varchar(26),sort_order int,UNIQUE(unit_id,word_id));
CREATE TABLE IF NOT EXISTS vocabulary.word_additional_meanings(id varchar(26) PRIMARY KEY,word_id varchar(26),part_of_speech varchar(100),meaning_vi text,sort_order int);
CREATE TABLE IF NOT EXISTS vocabulary.word_audio(id varchar(26) PRIMARY KEY,word_id varchar(26),audio_kind varchar(10),locale varchar(5),voice_gender varchar(10),audio_url text);
CREATE TABLE IF NOT EXISTS vocabulary.notebooks(id varchar(26) PRIMARY KEY,owner_user_id varchar(26),title varchar(250),description text,visibility varchar(10),updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE IF NOT EXISTS vocabulary.notebook_words(id varchar(26) PRIMARY KEY,notebook_id varchar(26),word_id varchar(26),sort_order int);
CREATE TABLE IF NOT EXISTS vocabulary.word_learning_state(id varchar(26) PRIMARY KEY,user_id varchar(26),unit_id varchar(26),word_id varchar(26),known boolean,flagged boolean,updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,UNIQUE(user_id,unit_id,word_id));
CREATE OR REPLACE VIEW vocabulary.book_catalog AS
 SELECT b.id,b.slug,b.title,b.level_code,b.cover_url,b.premium,b.sort_order,c.code AS collection_code,b.source_unit_count,b.source_item_count,
 (SELECT count(*) FROM vocabulary.units u WHERE u.book_id=b.id) AS loaded_unit_count,
 (SELECT count(*) FROM vocabulary.unit_words uw JOIN vocabulary.units u ON u.id=uw.unit_id WHERE u.book_id=b.id) AS loaded_item_count
 FROM vocabulary.books b JOIN vocabulary.collections c ON c.id=b.collection_id;

CREATE SCHEMA IF NOT EXISTS listening;
CREATE TABLE IF NOT EXISTS listening.audio_segment_words(word_id varchar(26) PRIMARY KEY,source_text text,words_json text,provenance text,updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP);
