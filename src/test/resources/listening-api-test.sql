CREATE SCHEMA IF NOT EXISTS listening;
CREATE TABLE IF NOT EXISTS listening.progress (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL,lesson_id varchar(26) NOT NULL,
 content_version varchar(64) NOT NULL,revision bigint NOT NULL,segment_id varchar(26) NOT NULL,
 mode varchar(10) NOT NULL,completed boolean NOT NULL,request_id varchar(36) NOT NULL,request_hash varchar(64) NOT NULL,
 updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(user_id,lesson_id)
);
