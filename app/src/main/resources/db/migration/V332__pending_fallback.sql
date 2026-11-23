-- Un cambio programado lleva también el respaldo de la organización y su tope, que rigen junto con el
-- modo en la fecha elegida. Antes el respaldo se guardaba en el acto aunque el modo esperara su fecha.
-- Solo agregados nullable: pending_fallback_to_org NULL con pending_mode presente significa "mantener el
-- respaldo vigente", que es lo que hacen los cambios ya programados antes de esta migración.

ALTER TABLE llm.function_availability_policy
  ADD COLUMN pending_fallback_to_org BOOLEAN,
  ADD COLUMN pending_fallback_cap_usd NUMERIC(12,4),
  ADD COLUMN pending_fallback_cap_period VARCHAR(8),
  ADD CONSTRAINT function_availability_policy_pending_fallback_chk
    CHECK ((pending_mode IS NOT NULL OR pending_fallback_to_org IS NULL)
       AND (pending_fallback_cap_usd IS NULL
         OR (pending_fallback_to_org AND pending_fallback_cap_usd > 0 AND pending_fallback_cap_period IS NOT NULL))
       AND (pending_fallback_cap_period IS NULL
         OR (pending_fallback_cap_usd IS NOT NULL AND pending_fallback_cap_period IN ('MONTH', 'WEEK', 'COURSE'))));

ALTER TABLE llm.course_function_policy
  ADD COLUMN pending_fallback_to_org BOOLEAN,
  ADD COLUMN pending_fallback_cap_usd NUMERIC(12,4),
  ADD COLUMN pending_fallback_cap_period VARCHAR(8),
  ADD CONSTRAINT course_function_policy_pending_fallback_chk
    CHECK ((pending_mode IS NOT NULL OR pending_fallback_to_org IS NULL)
       AND (pending_fallback_cap_usd IS NULL
         OR (pending_fallback_to_org AND pending_fallback_cap_usd > 0 AND pending_fallback_cap_period IS NOT NULL))
       AND (pending_fallback_cap_period IS NULL
         OR (pending_fallback_cap_usd IS NOT NULL AND pending_fallback_cap_period IN ('MONTH', 'WEEK', 'COURSE'))));
