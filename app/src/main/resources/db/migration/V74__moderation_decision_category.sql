-- MOD-H01 · EP-08: categoría pública de un bloqueo (contrato de moderación, sección 6.2).
--
-- 1) category: una de las siete categorías públicas (OFFENSIVE, HARASSMENT, THREAT, SEXUAL, VIOLENCE,
--    SELF_HARM, OTHER). Nullable: las decisiones ALLOW, PENDING y las anteriores a esta versión no la tienen.
--    Se guarda porque chat reintenta con la misma clave y se le responde la decisión guardada: sin la
--    columna, un BLOCK repetido volvería sin categoría.
-- 2) Es solo informativa para el docente y el ADMIN; nunca se le muestra al alumno. No guarda texto.
-- 3) Sin DML sobre filas existentes: quedan en NULL.

ALTER TABLE llm.moderation_decisions
  ADD COLUMN IF NOT EXISTS category VARCHAR(20);

ALTER TABLE llm.moderation_decisions
  ADD CONSTRAINT moderation_decisions_category_check
    CHECK (category IS NULL OR category IN
      ('OFFENSIVE', 'HARASSMENT', 'THREAT', 'SEXUAL', 'VIOLENCE', 'SELF_HARM', 'OTHER'));
