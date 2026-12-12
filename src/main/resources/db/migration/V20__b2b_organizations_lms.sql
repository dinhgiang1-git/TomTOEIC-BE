CREATE SCHEMA org;

CREATE TABLE org.organizations (
    id vocabulary.ulid PRIMARY KEY,
    name varchar(160) NOT NULL,
    slug varchar(120) NOT NULL UNIQUE,
    org_type varchar(20) NOT NULL CHECK (org_type IN ('UNIVERSITY', 'CENTER', 'ENTERPRISE')),
    target_toeic_score smallint NOT NULL DEFAULT 600 CHECK (target_toeic_score BETWEEN 300 AND 990),
    created_by varchar(26) NOT NULL REFERENCES auth.users(id),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE org.org_members (
    org_id vocabulary.ulid NOT NULL REFERENCES org.organizations(id) ON DELETE CASCADE,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    role varchar(16) NOT NULL CHECK (role IN ('ORG_ADMIN', 'TEACHER', 'STUDENT')),
    joined_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (org_id, user_id)
);

CREATE INDEX org_members_user_idx
    ON org.org_members(user_id, joined_at DESC);

CREATE TABLE org.classes (
    id vocabulary.ulid PRIMARY KEY,
    org_id vocabulary.ulid NOT NULL REFERENCES org.organizations(id) ON DELETE CASCADE,
    name varchar(160) NOT NULL,
    join_code varchar(8) NOT NULL UNIQUE CHECK (join_code = upper(join_code) AND length(join_code) = 8),
    target_score smallint NOT NULL CHECK (target_score BETWEEN 300 AND 990),
    teacher_id varchar(26) NOT NULL REFERENCES auth.users(id),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX org_classes_org_idx
    ON org.classes(org_id, created_at DESC);

CREATE INDEX org_classes_teacher_idx
    ON org.classes(teacher_id, created_at DESC);

CREATE TABLE org.class_enrollments (
    class_id vocabulary.ulid NOT NULL REFERENCES org.classes(id) ON DELETE CASCADE,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    enrolled_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (class_id, user_id)
);

CREATE INDEX class_enrollments_user_idx
    ON org.class_enrollments(user_id, enrolled_at DESC);

CREATE TABLE org.assignments (
    id vocabulary.ulid PRIMARY KEY,
    class_id vocabulary.ulid NOT NULL REFERENCES org.classes(id) ON DELETE CASCADE,
    title varchar(200) NOT NULL,
    task_type varchar(20) NOT NULL CHECK (task_type IN ('EXAM', 'SPEAKING', 'WRITING', 'VOCABULARY', 'BRIEF')),
    target_ref varchar(200) NOT NULL DEFAULT '',
    due_at timestamptz,
    created_by varchar(26) NOT NULL REFERENCES auth.users(id),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX org_assignments_class_idx
    ON org.assignments(class_id, due_at ASC, created_at DESC);

CREATE TABLE org.assignment_submissions (
    id vocabulary.ulid PRIMARY KEY,
    assignment_id vocabulary.ulid NOT NULL REFERENCES org.assignments(id) ON DELETE CASCADE,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    status varchar(16) NOT NULL CHECK (status IN ('COMPLETED')),
    score integer CHECK (score IS NULL OR score BETWEEN 0 AND 990),
    completed_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (assignment_id, user_id)
);

CREATE INDEX assignment_submissions_user_idx
    ON org.assignment_submissions(user_id, completed_at DESC);
