-- Cuaderno del alumno (SDD 19, F9): perfil del profesor. El alumno elige cómo quiere que le
-- explique el agente del cuaderno: opciones de un catálogo cerrado, un nombre y unas
-- indicaciones breves. Hay un perfil predeterminado por alumno y curso (conversation_id NULL)
-- y, opcionalmente, uno por conversación; borrar la conversación se lleva su perfil.

CREATE TABLE llm.notebook_tutor_profiles (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  UUID         NOT NULL,
  course_cohort_id UUID         NOT NULL,
  learner_id       UUID         NOT NULL,
  conversation_id  UUID         REFERENCES llm.agent_chat_conversations (id) ON DELETE CASCADE,
  display_name     VARCHAR(40),
  tone             VARCHAR(16)  NOT NULL CHECK (tone IN ('FRIENDLY', 'FORMAL', 'ENCOURAGING', 'DIRECT')),
  teaching_style   VARCHAR(16)  NOT NULL
    CHECK (teaching_style IN ('STEP_BY_STEP', 'EXAMPLES', 'ANALOGIES', 'SOCRATIC')),
  depth            VARCHAR(16)  NOT NULL CHECK (depth IN ('BASIC', 'INTERMEDIATE', 'ADVANCED')),
  answer_length    VARCHAR(16)  NOT NULL CHECK (answer_length IN ('BRIEF', 'NORMAL')),
  instructions     VARCHAR(300),
  updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Un predeterminado por alumno y curso.
CREATE UNIQUE INDEX notebook_tutor_profiles_default_uq
  ON llm.notebook_tutor_profiles (organization_id, course_cohort_id, learner_id)
  WHERE conversation_id IS NULL;

-- Un perfil por conversación.
CREATE UNIQUE INDEX notebook_tutor_profiles_conversation_uq
  ON llm.notebook_tutor_profiles (conversation_id)
  WHERE conversation_id IS NOT NULL;
