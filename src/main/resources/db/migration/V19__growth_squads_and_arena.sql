CREATE SCHEMA growth;

CREATE TABLE growth.squads (
    id vocabulary.ulid PRIMARY KEY,
    name varchar(120) NOT NULL CHECK (length(btrim(name)) > 0),
    invite_code varchar(8) NOT NULL UNIQUE CHECK (invite_code ~ '^[A-Z0-9]{8}$'),
    created_by varchar(26) NOT NULL REFERENCES auth.users(id),
    daily_goal_points integer NOT NULL DEFAULT 5 CHECK (daily_goal_points BETWEEN 1 AND 500),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE growth.squad_members (
    squad_id vocabulary.ulid NOT NULL REFERENCES growth.squads(id) ON DELETE CASCADE,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    role varchar(12) NOT NULL CHECK (role IN ('OWNER', 'MEMBER')),
    joined_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (squad_id, user_id)
);
CREATE INDEX growth_squad_members_user_idx ON growth.squad_members(user_id);

CREATE TABLE growth.weekly_arenas (
    id vocabulary.ulid PRIMARY KEY,
    week_key varchar(12) NOT NULL UNIQUE CHECK (week_key ~ '^[0-9]{4}-W[0-9]{2}$'),
    title varchar(200) NOT NULL CHECK (length(btrim(title)) > 0),
    test_id vocabulary.ulid REFERENCES exam.tests(id),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('UPCOMING', 'LIVE', 'ENDED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at)
);
CREATE INDEX growth_weekly_arenas_status_idx ON growth.weekly_arenas(status, ends_at DESC);

CREATE TABLE growth.weekly_entries (
    id vocabulary.ulid PRIMARY KEY,
    arena_id vocabulary.ulid NOT NULL REFERENCES growth.weekly_arenas(id) ON DELETE CASCADE,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    attempt_id vocabulary.ulid REFERENCES exam.attempts(id),
    listening_score smallint NOT NULL CHECK (listening_score BETWEEN 0 AND 495),
    reading_score smallint NOT NULL CHECK (reading_score BETWEEN 0 AND 495),
    total_score smallint NOT NULL CHECK (total_score BETWEEN 0 AND 990),
    duration_seconds integer NOT NULL CHECK (duration_seconds BETWEEN 1 AND 14400),
    submitted_at timestamptz NOT NULL DEFAULT now(),
    share_token varchar(32) NOT NULL UNIQUE CHECK (share_token ~ '^[a-z0-9]{12,32}$'),
    UNIQUE (arena_id, user_id),
    CHECK (total_score = listening_score + reading_score)
);
CREATE INDEX growth_weekly_entries_rank_idx ON growth.weekly_entries(arena_id, total_score DESC, duration_seconds ASC, submitted_at ASC, id ASC);
CREATE INDEX growth_weekly_entries_user_idx ON growth.weekly_entries(user_id, submitted_at DESC);
