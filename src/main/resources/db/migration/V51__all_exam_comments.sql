-- Keep numeric sample keys and existing threads; published tests use exam:<stable test ID>.
ALTER TABLE exam.sample_comments DROP CONSTRAINT sample_comments_paper_check;
ALTER TABLE exam.sample_comments ALTER COLUMN paper TYPE varchar(40) USING paper::varchar;
