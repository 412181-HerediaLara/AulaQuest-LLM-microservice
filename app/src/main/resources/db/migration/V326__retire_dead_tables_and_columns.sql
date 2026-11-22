-- A3 (decisiones 9, 12 y 19): limpieza de tablas y columnas que ningún código de main lee ni escribe.
-- Inventario de uso hecho sobre main y sobre los repos de ~/repos: solo las crearon V27, V103, V111 y V306.
--
--   * llm.verification_policies (V111): el gobierno de verificación se retiró en la 4.29.0.
--   * llm.golden_set_case_subcriterion_references (V103): sin lector ni escritor.
--   * llm.rubric_subcriteria (V103): sin lector ni escritor. Solo la referencia por FK
--     llm.calibration_subcriterion_metrics.subcriterion_id; esa tabla se conserva porque
--     CalibrationMetricsRepository.findByRun la lee, así que se le quita la FK y nada más.
--   * llm.resolved_verification_candidates (V306): el mecanismo de casos de verificación se sacó (decisión 12).
--   * llm.pending_evaluations (V2 y V6) y su tipo llm.evaluation_state: la cola vieja de evaluaciones pendientes
--     por desafío. La retiró la compuerta de calibración (decisión 8, A5), que estaciona el intento en la cola
--     diferida; nada la llena ni la lee (PendingEvaluationWorker, queue/resumeNext y queueWhenUnavailable se
--     sacaron, y los lectores de conteo y listado dejaron de consultarla). Verificado también en ~/repos.
--   * expiration_days de llm.institutional_calibration_profiles y llm.course_calibration_profiles (V27):
--     la expiración por tiempo se retiró en 476da817b y nada las usa.
--
-- Se conservan llm.calibration_policies y llm.calibration_subcriterion_metrics, que siguen teniendo lectores
-- vivos (límites de calibración y métricas de una corrida).
--
-- Nada se borra a ciegas, como en V300: si alguna tabla tiene filas, o alguna columna tiene un valor,
-- la migración aborta para no perder datos de un entorno que sí los tenga.

DO $guard$
DECLARE
  retired TEXT;
  total BIGINT;
BEGIN
  FOREACH retired IN ARRAY ARRAY[
    'verification_policies',
    'golden_set_case_subcriterion_references',
    'rubric_subcriteria',
    'resolved_verification_candidates',
    'pending_evaluations'] LOOP
    EXECUTE format('SELECT count(*) FROM llm.%I', retired) INTO total;
    IF total > 0 THEN
      RAISE EXCEPTION 'V310 abortada: llm.% tiene % fila(s); revisalas antes de retirar la tabla', retired, total;
    END IF;
  END LOOP;

  FOREACH retired IN ARRAY ARRAY['institutional_calibration_profiles', 'course_calibration_profiles'] LOOP
    EXECUTE format('SELECT count(*) FROM llm.%I WHERE expiration_days IS NOT NULL', retired) INTO total;
    IF total > 0 THEN
      RAISE EXCEPTION 'V310 abortada: llm.%.expiration_days tiene % valor(es); revisalos antes de retirar la columna',
        retired, total;
    END IF;
  END LOOP;
END
$guard$;

-- Hijas primero, según el orden de sus FK.
DROP TABLE llm.resolved_verification_candidates;
-- Solo existía para la FK de esa tabla.
DROP INDEX llm.evaluation_doubts_evaluation_scope_uq;
DROP TABLE llm.golden_set_case_subcriterion_references;

ALTER TABLE llm.calibration_subcriterion_metrics
  DROP CONSTRAINT calibration_subcriterion_metrics_subcriterion_id_fkey;

DROP TABLE llm.rubric_subcriteria;
DROP TABLE llm.verification_policies;

-- Sus índices, la FK a la corrida y el CHECK de estados caen con la tabla; el tipo de estado era solo suyo.
DROP TABLE llm.pending_evaluations;
DROP TYPE llm.evaluation_state;

ALTER TABLE llm.institutional_calibration_profiles DROP COLUMN expiration_days;
ALTER TABLE llm.course_calibration_profiles DROP COLUMN expiration_days;
