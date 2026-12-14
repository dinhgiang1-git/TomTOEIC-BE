CREATE SCHEMA IF NOT EXISTS listening;
CREATE TABLE IF NOT EXISTS listening.videos (
 id varchar(26) PRIMARY KEY, youtube_id varchar(11) NOT NULL UNIQUE,
 slug varchar(120) NOT NULL UNIQUE, title varchar(240) NOT NULL,
 channel varchar(80) NOT NULL, level varchar(8) NOT NULL,
 catalog_active boolean NOT NULL DEFAULT true,duration_ms integer,metadata text NOT NULL, content_version varchar(64) NOT NULL,
 updated_at timestamp with time zone NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS listening.video_cues (
 id varchar(26) PRIMARY KEY, video_id varchar(26) NOT NULL REFERENCES listening.videos(id),
 source_key varchar(120) NOT NULL, position integer NOT NULL CHECK(position>=0),
 start_ms integer NOT NULL CHECK(start_ms>=0), end_ms integer NOT NULL CHECK(end_ms>start_ms),
 text_en varchar(2000) NOT NULL, text_vi varchar(2000),words_json jsonb, active boolean NOT NULL,
 UNIQUE(video_id,source_key)
);
CREATE INDEX IF NOT EXISTS video_cues_video_idx ON listening.video_cues(video_id,active,position);
CREATE TABLE IF NOT EXISTS listening.video_sources (
 id varchar(26) PRIMARY KEY, video_id varchar(26) NOT NULL REFERENCES listening.videos(id),
 checksum varchar(64) NOT NULL, snapshot text NOT NULL, imported_at timestamp with time zone NOT NULL DEFAULT now(),
 UNIQUE(video_id,checksum)
);
CREATE TABLE IF NOT EXISTS listening.video_progress (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 video_id varchar(26) NOT NULL REFERENCES listening.videos(id),content_version varchar(64) NOT NULL,
 revision bigint NOT NULL CHECK(revision>0),position_ms integer NOT NULL CHECK(position_ms BETWEEN 0 AND 86400000),
 cue_id varchar(26),mode varchar(10) NOT NULL CHECK(mode IN ('listen','dictation','shadow')),
 completed boolean NOT NULL,request_id varchar(36) NOT NULL,request_hash varchar(64) NOT NULL,
 updated_at timestamp with time zone NOT NULL DEFAULT now(),UNIQUE(user_id,video_id)
);
