CREATE SCHEMA support;
CREATE TABLE support.messages (
    id vocabulary.ulid PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    sender varchar(12) NOT NULL CHECK(sender IN ('learner','support')),
    body varchar(2000) NOT NULL DEFAULT '',
    image text CHECK(image IS NULL OR octet_length(image)<=1398130),
    client_request_id varchar(36),request_hash varchar(64),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK(length(trim(body))>0 OR image IS NOT NULL),
    UNIQUE(user_id,sender,client_request_id)
);
CREATE INDEX support_messages_timeline_idx ON support.messages(user_id,created_at DESC,id DESC);
