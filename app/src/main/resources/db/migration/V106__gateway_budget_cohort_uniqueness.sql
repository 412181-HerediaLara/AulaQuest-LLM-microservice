-- V86 (Carril A): unicidad de cuota agregada por curso-cohorte (D-158).
-- Integración de Fase 4 renumerada desde V48. Decisión del usuario 2026-10-03:
-- el sujeto disponible para la cuota agregada es el curso-cohorte. V55 sólo
-- declara unicidad por `owner_user_id` (`gateway_budget_one_run_per_user_uq`);
-- sin un índice por cohorte la exclusión de una corrida simultánea por cohorte
-- quedaría sólo en código. Este índice la impone en la base. No crea tablas ni
-- columnas y no toca V55 ni migraciones anteriores.
-- Al integrar el carril A se renumera a V56 (secuencia A V55-V57).

CREATE UNIQUE INDEX IF NOT EXISTS gateway_budget_one_run_per_cohort_uq
  ON llm.gateway_budget_reservations (course_cohort_id, function_key, period_start)
  WHERE status = 'HELD' AND function_key = 'EVALUATOR';
