ALTER TABLE support.messages ADD COLUMN admin_read_at timestamp with time zone;
ALTER TABLE support.messages ADD COLUMN learner_read_at timestamp with time zone;
CREATE INDEX support_messages_unread_idx ON support.messages(sender,admin_read_at,user_id);
CREATE TABLE support.email_outbox (
    message_id varchar(26) PRIMARY KEY REFERENCES support.messages(id) ON DELETE CASCADE,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at timestamp with time zone
);
