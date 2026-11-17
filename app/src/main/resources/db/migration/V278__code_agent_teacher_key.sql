-- Keep disabled activations as history, as for the other shared uses in V261.
ALTER TABLE llm.personal_key_course_activation
  DROP CONSTRAINT personal_key_course_activation_function_check;
ALTER TABLE llm.personal_key_course_activation
  ADD CONSTRAINT personal_key_course_activation_function_check
  CHECK (function IN ('generator', 'tutor', 'moderator', 'authoring', 'practical_grader',
    'open_answer_grader', 'agent', 'evaluator', 'embedding', 'code_agent'));

CREATE UNIQUE INDEX personal_key_course_activation_one_code_agent_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'code_agent' AND enabled;
