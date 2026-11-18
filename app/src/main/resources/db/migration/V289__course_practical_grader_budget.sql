-- V289 an admin can raise or lower the practical grading budget of one course.
CREATE TABLE llm.course_practical_grader_budget (
    course_cohort_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    cap_usd numeric(12,4) NOT NULL CHECK (cap_usd >= 0),
    window_days integer NOT NULL CHECK (window_days > 0),
    updated_by_user_id uuid,
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (organization_id, course_cohort_id)
);
