ALTER TABLE exam.sample_comments
    ADD COLUMN reply_to_id bigint REFERENCES exam.sample_comments(id) ON DELETE SET NULL;
