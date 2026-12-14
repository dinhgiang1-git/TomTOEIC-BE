ALTER TABLE listening.video_cues ADD COLUMN words_json jsonb;
ALTER TABLE listening.videos ADD COLUMN duration_ms integer CHECK(duration_ms IS NULL OR duration_ms>0);
ALTER TABLE listening.video_cues ADD CONSTRAINT video_cue_membership UNIQUE(video_id,id);
CREATE TABLE listening.audio_segment_words (
 word_id vocabulary.ulid PRIMARY KEY REFERENCES vocabulary.words(id) ON DELETE CASCADE,
 source_text varchar(2000) NOT NULL,words_json jsonb NOT NULL,provenance jsonb NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE listening.video_cue_flags (
 user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 video_id vocabulary.ulid NOT NULL REFERENCES listening.videos(id) ON DELETE CASCADE,
 cue_id vocabulary.ulid NOT NULL,created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(user_id,cue_id),FOREIGN KEY(video_id,cue_id) REFERENCES listening.video_cues(video_id,id) ON DELETE CASCADE
);
CREATE INDEX video_cue_flags_user_video_idx ON listening.video_cue_flags(user_id,video_id);
CREATE TABLE listening.audio_cue_flags (
 user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 lesson_id vocabulary.ulid NOT NULL REFERENCES vocabulary.units(id) ON DELETE CASCADE,
 cue_id vocabulary.ulid NOT NULL,created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(user_id,lesson_id,cue_id),FOREIGN KEY(lesson_id,cue_id) REFERENCES vocabulary.unit_words(unit_id,word_id) ON DELETE CASCADE
);
CREATE INDEX audio_cue_flags_user_lesson_idx ON listening.audio_cue_flags(user_id,lesson_id);
