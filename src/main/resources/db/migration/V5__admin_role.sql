ALTER TABLE auth.users ADD COLUMN role varchar(10) NOT NULL DEFAULT 'USER'
    CHECK (role IN ('USER', 'ADMIN'));

-- Promote the designated existing account only when linked through verified Google sign-in.
UPDATE auth.users SET role = 'ADMIN'
WHERE email = 'tomtoeic.work@gmail.com' AND google_subject IS NOT NULL;
