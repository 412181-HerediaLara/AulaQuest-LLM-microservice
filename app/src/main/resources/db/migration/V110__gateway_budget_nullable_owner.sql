-- V90: permitir owner_user_id NULL en reservas cuyo sujeto es cohorte (D-158).
-- El sujeto disponible en flujos diferidos es el curso-cohorte (course_cohort_id),
-- con exclusión impuesta por el índice gateway_budget_one_run_per_cohort_uq (V86).
-- Para no guardar UUIDs de cohorte en columnas de usuario, owner_user_id pasa a ser nullable.
-- Cuando exista un usuario real (ej. otros flujos / docente), se mantiene owner_user_id.

ALTER TABLE llm.gateway_budget_reservations
  ALTER COLUMN owner_user_id DROP NOT NULL;
