CREATE TABLE auth.users (
    id varchar(26) PRIMARY KEY CHECK (id ~ '^[0-7][0-9A-HJKMNP-TV-Z]{25}$'),
    email varchar(254) NOT NULL UNIQUE CHECK (email = lower(email)),
    display_name varchar(100) NOT NULL,
    password_hash varchar(255),
    google_subject varchar(255) UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (password_hash IS NOT NULL OR google_subject IS NOT NULL)
);

CREATE TABLE auth.sessions (
    id varchar(26) PRIMARY KEY CHECK (id ~ '^[0-7][0-9A-HJKMNP-TV-Z]{25}$'),
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    refresh_hash varchar(64) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz
);
CREATE INDEX sessions_user_id_idx ON auth.sessions(user_id);
CREATE INDEX sessions_expires_at_idx ON auth.sessions(expires_at);
