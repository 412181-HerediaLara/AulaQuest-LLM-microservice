-- Prompt detallado del evaluador del tutor que aprobó el docente, por versión de rúbrica.
-- Origen GENERATED si lo aceptó tal como lo propuso el asistente, EDITED si lo cambió.
-- Una versión publicada no se puede modificar (trigger rubric_version_v2_immutable); agregar
-- columnas no dispara ese trigger. Sin prompt aprobado, la calibración usa user_prompt.
ALTER TABLE llm.rubric_version_v2
  ADD COLUMN detailed_prompt TEXT,
  ADD COLUMN detailed_prompt_origin VARCHAR(16)
    CHECK (detailed_prompt_origin IN ('GENERATED', 'EDITED')),
  ADD COLUMN detailed_prompt_generator_version VARCHAR(64),
  ADD COLUMN detailed_prompt_approved_by UUID,
  ADD COLUMN detailed_prompt_approved_at TIMESTAMPTZ,
  ADD CONSTRAINT rubric_version_v2_detailed_prompt_complete
    CHECK (detailed_prompt IS NULL OR
      (detailed_prompt_origin IS NOT NULL AND detailed_prompt_approved_at IS NOT NULL));
