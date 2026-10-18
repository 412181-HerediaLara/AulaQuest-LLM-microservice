-- Esquema propio del simulador de laboratorio (platform-fixtures).
-- Solo datos externos simulados; no comparte base ni migraciones con llm-service (app/).

CREATE TABLE fixture_user (
    id           UUID PRIMARY KEY,
    username     VARCHAR(64)  NOT NULL UNIQUE,
    display_name VARCHAR(120) NOT NULL,
    active       BOOLEAN      NOT NULL DEFAULT TRUE
);

CREATE TABLE fixture_role (
    code        VARCHAR(40)  PRIMARY KEY,
    description VARCHAR(200) NOT NULL
);

CREATE TABLE fixture_user_role (
    user_id   UUID        NOT NULL REFERENCES fixture_user (id),
    role_code VARCHAR(40) NOT NULL REFERENCES fixture_role (code),
    PRIMARY KEY (user_id, role_code)
);

CREATE TABLE lab_session (
    id         UUID PRIMARY KEY,
    user_id    UUID         NOT NULL REFERENCES fixture_user (id),
    label      VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL
);

CREATE TABLE course (
    id   UUID PRIMARY KEY,
    code VARCHAR(32)  NOT NULL UNIQUE,
    name VARCHAR(160) NOT NULL
);

CREATE TABLE cohort_role (
    code        VARCHAR(40)  PRIMARY KEY,
    description VARCHAR(200) NOT NULL
);

CREATE TABLE course_cohort (
    id        UUID PRIMARY KEY,
    course_id UUID        NOT NULL REFERENCES course (id),
    name      VARCHAR(80) NOT NULL,
    status    VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE', 'CLOSED')),
    UNIQUE (course_id, name)
);

CREATE TABLE cohort_membership (
    cohort_id UUID        NOT NULL REFERENCES course_cohort (id),
    user_id   UUID        NOT NULL REFERENCES fixture_user (id),
    role_code VARCHAR(40) NOT NULL REFERENCES cohort_role (code),
    PRIMARY KEY (cohort_id, user_id)
);

CREATE INDEX idx_cohort_membership_user ON cohort_membership (user_id);
