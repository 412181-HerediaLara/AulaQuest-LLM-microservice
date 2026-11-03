-- Decisión de cada curso sobre la calibración institucional que armó el admin
-- (plantilla del perfil institucional vigente). Tabla nueva: no toca ninguna
-- tabla anterior. Un curso sin fila no decidió todavía.
CREATE TABLE llm.course_institutional_adoption (
  course_id UUID NOT NULL,
  rubric_version_id UUID NOT NULL REFERENCES llm.rubric_version_v2(id) ON DELETE RESTRICT,
  decision VARCHAR(16) NOT NULL CHECK (decision IN ('ACCEPTED', 'REJECTED')),
  decided_by_user_id UUID NOT NULL,
  curso_cohorte_id UUID NOT NULL,
  decided_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (course_id, rubric_version_id)
);
CREATE INDEX course_institutional_adoption_course_idx
  ON llm.course_institutional_adoption (course_id, decided_at DESC);
