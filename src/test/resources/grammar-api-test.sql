CREATE SCHEMA IF NOT EXISTS grammar;
CREATE TABLE IF NOT EXISTS grammar.books(id varchar(26) PRIMARY KEY,slug varchar(150) UNIQUE,title varchar(250),subtitle text,level_code varchar(2),description text,position int,cover_url text,premium boolean,free_lesson_slug varchar(150),source_lesson_count int);
CREATE TABLE IF NOT EXISTS grammar.lessons(id varchar(26) PRIMARY KEY,book_id varchar(26),slug varchar(150),title_vi text,title_en text,topic_vi text,available boolean,position int,source_pattern_count int);
CREATE TABLE IF NOT EXISTS grammar.patterns(id varchar(26) PRIMARY KEY,lesson_id varchar(26),slug varchar(150),position int,structure text,short_meaning text,definition text,scope text,note text,details_loaded boolean,first_example_id varchar(26));
CREATE TABLE IF NOT EXISTS grammar.examples(id varchar(26) PRIMARY KEY,pattern_id varchar(26),position int,example_en text,example_vi text,audio_url text,audio_url_female text);
CREATE TABLE IF NOT EXISTS grammar.exercises(id varchar(26) PRIMARY KEY,pattern_id varchar(26),direction varchar(8),position int,sentence_en text,sentence_vi text,hint text);
CREATE OR REPLACE VIEW grammar.book_catalog AS SELECT b.*,
 (SELECT count(*) FROM grammar.lessons l WHERE l.book_id=b.id) AS loaded_lesson_count,
 (SELECT count(*) FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id WHERE l.book_id=b.id) AS loaded_pattern_count,
 (SELECT count(*) FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id WHERE l.book_id=b.id AND p.details_loaded) AS detailed_pattern_count
FROM grammar.books b;
