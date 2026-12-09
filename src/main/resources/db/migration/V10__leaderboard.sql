CREATE SCHEMA leaderboard;
CREATE TABLE leaderboard.awards (
    id vocabulary.ulid PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    kind varchar(12) NOT NULL CHECK(kind IN ('GRAMMAR','VOCABULARY')),
    content_id vocabulary.ulid NOT NULL,
    earned_at timestamptz NOT NULL,
    earned_on date NOT NULL,
    UNIQUE(user_id,kind,content_id)
);
CREATE INDEX leaderboard_awards_user_idx ON leaderboard.awards(user_id);
CREATE TABLE leaderboard.activity_days (
    id vocabulary.ulid PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    activity_date date NOT NULL,
    first_verified_at timestamptz NOT NULL,
    UNIQUE(user_id,activity_date)
);
CREATE INDEX leaderboard_days_date_idx ON leaderboard.activity_days(activity_date,user_id);
