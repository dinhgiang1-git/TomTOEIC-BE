ALTER TABLE exam.question_groups
    ADD COLUMN IF NOT EXISTS clip_audio_url varchar(500);
