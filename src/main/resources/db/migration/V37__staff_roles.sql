-- OWNER is derived from the configured, Google-linked admin and cannot be assigned.
ALTER TABLE auth.users DROP CONSTRAINT users_role_check;
ALTER TABLE auth.users ADD CONSTRAINT users_role_check
    CHECK (role IN ('USER', 'ADMIN', 'EDITOR', 'SUPPORT'));
