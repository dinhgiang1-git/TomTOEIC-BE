CREATE TABLE IF NOT EXISTS vocabulary.review_cards (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 word_id varchar(26) NOT NULL REFERENCES vocabulary.words(id) ON DELETE CASCADE,
 state varchar(16) NOT NULL DEFAULT 'NEW' CHECK(state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
 stability double precision NOT NULL DEFAULT 0 CHECK(stability>=0),difficulty double precision NOT NULL DEFAULT 5 CHECK(difficulty BETWEEN 1 AND 10),
 elapsed_days integer NOT NULL DEFAULT 0 CHECK(elapsed_days>=0),scheduled_days integer NOT NULL DEFAULT 0 CHECK(scheduled_days>=0),
 reps integer NOT NULL DEFAULT 0 CHECK(reps>=0),lapses integer NOT NULL DEFAULT 0 CHECK(lapses>=0),revision bigint NOT NULL DEFAULT 0 CHECK(revision>=0),
 due_at timestamp with time zone NOT NULL DEFAULT now(),last_reviewed_at timestamp with time zone,updated_at timestamp with time zone NOT NULL DEFAULT now(),UNIQUE(user_id,word_id)
);
CREATE INDEX IF NOT EXISTS review_cards_user_due_idx ON vocabulary.review_cards(user_id,due_at,id);
CREATE TABLE IF NOT EXISTS vocabulary.review_logs (
 id varchar(26) PRIMARY KEY,card_id varchar(26) NOT NULL REFERENCES vocabulary.review_cards(id) ON DELETE CASCADE,
 user_id varchar(26) NOT NULL REFERENCES auth.users(id),rating smallint NOT NULL CHECK(rating BETWEEN 1 AND 4),
 state_before varchar(16) NOT NULL,scheduled_days integer NOT NULL,duration_ms integer CHECK(duration_ms IS NULL OR duration_ms BETWEEN 0 AND 3600000),
 request_id varchar(36) NOT NULL,request_hash varchar(64) NOT NULL,response_payload text NOT NULL,
 reviewed_at timestamp with time zone NOT NULL DEFAULT now(),UNIQUE(user_id,request_id)
);
CREATE INDEX IF NOT EXISTS review_logs_user_time_idx ON vocabulary.review_logs(user_id,reviewed_at DESC);
