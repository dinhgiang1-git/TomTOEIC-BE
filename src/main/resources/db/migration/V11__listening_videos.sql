CREATE TABLE listening.videos (
 id vocabulary.ulid PRIMARY KEY, youtube_id varchar(11) NOT NULL UNIQUE,
 slug varchar(120) NOT NULL UNIQUE, title varchar(240) NOT NULL,
 channel varchar(80) NOT NULL, level varchar(8) NOT NULL,
 metadata text NOT NULL, content_version varchar(64) NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE listening.video_cues (
 id vocabulary.ulid PRIMARY KEY, video_id vocabulary.ulid NOT NULL REFERENCES listening.videos(id),
 source_key varchar(120) NOT NULL, position integer NOT NULL CHECK(position>=0),
 start_ms integer NOT NULL CHECK(start_ms>=0), end_ms integer NOT NULL CHECK(end_ms>start_ms),
 text_en varchar(2000) NOT NULL, text_vi varchar(2000), active boolean NOT NULL,
 UNIQUE(video_id,source_key)
);
CREATE INDEX video_cues_video_idx ON listening.video_cues(video_id,active,position);
CREATE TABLE listening.video_sources (
 id vocabulary.ulid PRIMARY KEY, video_id vocabulary.ulid NOT NULL REFERENCES listening.videos(id),
 checksum varchar(64) NOT NULL, snapshot text NOT NULL, imported_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(video_id,checksum)
);
CREATE TABLE listening.video_progress (
 id vocabulary.ulid PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 video_id vocabulary.ulid NOT NULL REFERENCES listening.videos(id),content_version varchar(64) NOT NULL,
 revision bigint NOT NULL CHECK(revision>0),position_ms integer NOT NULL CHECK(position_ms BETWEEN 0 AND 86400000),
 cue_id vocabulary.ulid,mode varchar(10) NOT NULL CHECK(mode IN ('listen','dictation','shadow')),
 completed boolean NOT NULL,request_id varchar(36) NOT NULL,request_hash varchar(64) NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT now(),UNIQUE(user_id,video_id)
);
ALTER TABLE leaderboard.awards DROP CONSTRAINT awards_kind_check;
ALTER TABLE leaderboard.awards ADD CONSTRAINT awards_kind_check CHECK(kind IN ('GRAMMAR','VOCABULARY','VIDEO'));
