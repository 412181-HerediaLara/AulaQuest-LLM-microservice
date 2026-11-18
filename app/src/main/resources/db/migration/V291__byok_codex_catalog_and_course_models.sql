-- Catálogo BYOK de Codex y varios modelos por proveedor y función en la política del curso.
--
-- La política del curso deja de tener un solo modelo por proveedor y función: cada fila conserva
-- su `position`, que ordena las alternativas que el turno prueba de izquierda a derecha. Las filas
-- existentes (hoy una por proveedor y función) quedan tal cual y siguen siendo válidas.

ALTER TABLE llm.course_student_key_model DROP CONSTRAINT course_student_key_model_pkey;
ALTER TABLE llm.course_student_key_model
  ADD CONSTRAINT course_student_key_model_pkey
    PRIMARY KEY (organization_id, course_cohort_id, provider, function, deployment_id);

-- La prioridad es única dentro de cada proveedor y función del curso.
CREATE UNIQUE INDEX course_student_key_model_position_uq
  ON llm.course_student_key_model (organization_id, course_cohort_id, function, provider, position);

-- Los modelos de Codex del catálogo viven en `model_deployments` con `credential_id IS NULL`: la
-- credencial siempre es la del alumno. El trigger de V222 solo completa `organization_id` cuando hay
-- credencial, así que la fila debe traerla explícita; este CHECK lo exige para el proveedor Codex.
ALTER TABLE llm.model_deployments ADD CONSTRAINT model_deployments_codex_catalog_org_chk
  CHECK (provider_key <> 'chatgpt-codex' OR credential_id IS NOT NULL OR organization_id IS NOT NULL);

-- Búsqueda del catálogo de Codex por organización, sin tocar los índices del evaluador ni de la
-- calibración, que son parciales y no aplican a estas filas.
CREATE INDEX model_deployments_codex_catalog_idx
  ON llm.model_deployments (organization_id, model_id)
  WHERE provider_key = 'chatgpt-codex' AND credential_id IS NULL;
