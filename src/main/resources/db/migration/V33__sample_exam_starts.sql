CREATE TABLE exam.sample_starts (
    paper smallint NOT NULL CHECK (paper BETWEEN 1 AND 10),
    user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    started_ms bigint NOT NULL CHECK (started_ms > 0),
    PRIMARY KEY (paper, user_id, started_ms)
);
