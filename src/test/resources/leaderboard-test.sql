CREATE SCHEMA IF NOT EXISTS leaderboard;
CREATE TABLE IF NOT EXISTS leaderboard.awards(id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),kind varchar(12) NOT NULL,content_id varchar(26) NOT NULL,earned_at timestamp with time zone NOT NULL,earned_on date NOT NULL,UNIQUE(user_id,kind,content_id));
CREATE TABLE IF NOT EXISTS leaderboard.activity_days(id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),activity_date date NOT NULL,first_verified_at timestamp with time zone NOT NULL,UNIQUE(user_id,activity_date));
