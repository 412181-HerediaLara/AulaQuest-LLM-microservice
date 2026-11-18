-- V288 the models an organization admits for practical grading; an empty list admits any chat model, as before.
CREATE TABLE llm.practical_grader_allowed_model (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    provider_key varchar(64) NOT NULL,
    model_id varchar(255) NOT NULL,
    created_at timestamptz NOT NULL,
    created_by_user_id uuid,
    CONSTRAINT uk_practical_grader_allowed_model UNIQUE (organization_id, provider_key, model_id)
);
CREATE INDEX idx_practical_grader_allowed_model_org ON llm.practical_grader_allowed_model (organization_id);
