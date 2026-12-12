CREATE SCHEMA IF NOT EXISTS grammar;
CREATE TABLE IF NOT EXISTS grammar.mcq_questions(id varchar(26) PRIMARY KEY,pattern_id varchar(26) NOT NULL,example_id varchar(26) NOT NULL,source_sentence text NOT NULL,document text NOT NULL,revision bigint NOT NULL DEFAULT 0,published boolean NOT NULL DEFAULT false,reviewer_id varchar(26),updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP);
