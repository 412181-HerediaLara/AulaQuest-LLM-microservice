ALTER TABLE llm.assistant_step
    ADD COLUMN classifier_prompt_tokens INTEGER CHECK (classifier_prompt_tokens >= 0),
    ADD COLUMN classifier_completion_tokens INTEGER CHECK (classifier_completion_tokens >= 0);
