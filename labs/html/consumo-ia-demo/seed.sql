-- labs/html/consumo-ia-demo/seed.sql
-- Sembrado SOLO PARA LA DEMO LOCAL del consumo y costo de IA (HU H). No es una migración Flyway: lo
-- ejecuta el servicio de un solo uso `consumo-ia-seed` de compose.consumo-ia-demo.yaml contra la base
-- local del compose. Solo INSERT sobre tablas que ya existen (V82, V88 y V91); no altera ni borra nada.
-- Todos los datos son sintéticos: ninguna persona ni importe es real.
--
-- Es idempotente: si ya hay filas marcadas con request_id 'demo-seed-%', no repite.
-- Los UUID coinciden con los de labs/html/consumo-ia-demo/roster.json y courses-expectations.json.
--
-- Qué siembra:
--   * ai_call_log: tres meses (el actual y los dos anteriores) con todos los dominios, dos proveedores,
--     errores y latencias; comisión A (con IA), comisión B (sin IA) y consumo sin curso (platform).
--   * ai_provider_funds: dos proveedores, uno con una recarga posterior.
--   * course_ai_budget y student_ai_allocation: bolsa de la comisión A, reparto del profesor a ocho
--     alumnos; tres alumnos (los García) y uno más quedan sin asignación para repartir desde cero.
-- Cifra de control: al terminar emite un NOTICE con el costo del mes en curso que ve el ADMIN por
-- defecto (cursos con IA y consumo sin curso); debe coincidir con el «Costo del mes» del Resumen.

DO $seed$
DECLARE
  course_a CONSTANT uuid := 'c0a80101-0000-4000-8000-000000000001';
  course_b CONSTANT uuid := 'c0a80102-0000-4000-8000-000000000002';
  admin_id CONSTANT uuid := '027087c0-2d34-4a52-8815-b6a93f958b2b';
  prof_a   CONSTANT uuid := 'dfd04f84-61b2-4b8b-869d-7086f3016b91';
  students_a CONSTANT uuid[] := ARRAY[
    '3a421786-5163-4478-8525-ed26d7887bfe', '0b7141de-7239-477b-8693-f51d5a73536f',
    '0a282cbe-1a87-4794-82c1-1cd786365ae2', '8b73f9d4-f2c5-4f6b-8388-6af19d61c97a',
    '130e0989-3a03-4c3e-8bc2-d08fcd1af72a', '60ce748e-6f5d-46d2-8a97-37296794aa3d',
    '0011eaa7-967c-439a-8fb3-8c3d54f45e45', '4f8ae491-215b-4d33-88dc-e8769efdf799',
    'a64a03b4-9334-40cb-8138-d2121669d7dd', 'f5f04d73-238c-4b92-889a-63e945723e88',
    'dc6a09f0-c39a-4ba9-81b4-0e724c3e68f4', '9d2b2452-a5ca-4b75-8def-be10c0c21460']::uuid[];
  students_b CONSTANT uuid[] := ARRAY[
    '5666ebf5-22ac-4cc4-87ed-ccc0e893e01d', '6213e58b-82bb-4a88-8821-d4f1ac39d29e',
    'af6d995a-b09e-4c84-8141-13059ea7a838']::uuid[];
  -- 20 casillas con el peso de cada dominio (las llamadas de la comisión B y las sin curso se asignan aparte).
  domains CONSTANT text[] := ARRAY['tutor','tutor','tutor','tutor','tutor','tutor','tutor','agent',
    'evaluator','evaluator','evaluator','rag','generator','rag','personalized_challenge',
    'open_answer_grader','generator','moderation','agent','tutor'];
  month_start timestamptz := date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC';
  total_alloc numeric(12,4);
BEGIN
  IF EXISTS (SELECT 1 FROM llm.ai_call_log WHERE request_id LIKE 'demo-seed-%') THEN
    RAISE NOTICE 'La demo ya estaba sembrada: no se repite.';
    RETURN;
  END IF;

  -- Consumo de tres meses. m = 0 es el mes en curso (las fechas no pasan de ahora).
  INSERT INTO llm.ai_call_log (occurred_at, function_key, provider, model, domain, course_cohort_id,
      user_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts,
      request_id)
  SELECT
    ms + make_interval(mins => ((n * 7919) % win)::int),
    CASE d WHEN 'tutor' THEN 'TUTOR' WHEN 'evaluator' THEN 'EVALUATOR' WHEN 'open_answer_grader' THEN 'EVALUATOR'
           WHEN 'generator' THEN 'GENERATOR'
           WHEN 'moderation' THEN 'MODERATOR' WHEN 'rag' THEN 'EMBEDDING' ELSE 'TUTOR' END,
    prov, CASE prov WHEN 'groq' THEN 'llama-3.3-70b-versatile' ELSE 'openai/gpt-4o-mini' END,
    d, course, usr,
    CASE WHEN course = course_b THEN false WHEN course IS NULL THEN NULL ELSE true END,
    tin, tout,
    CASE WHEN failed THEN 0
         ELSE round(((tin * 0.02 + tout * 0.05) / 1000.0) * CASE prov WHEN 'groq' THEN 1.0 ELSE 1.5 END, 8) END,
    400 + (n * 97) % 1900, CASE WHEN failed THEN 'ERROR' ELSE 'OK' END, CASE WHEN failed THEN 2 ELSE 1 END,
    'demo-seed-' || m || '-' || n
  FROM (
    SELECT g.m, n,
      month_start - make_interval(months => g.m) AS ms,
      CASE WHEN g.m = 0 THEN greatest((extract(epoch FROM now() - month_start) / 60)::int - 5, 1)
           ELSE ((extract(epoch FROM (month_start - make_interval(months => g.m - 1))
                 - (month_start - make_interval(months => g.m))) / 60)::int) END AS win,
      CASE WHEN n % 3 = 0 THEN 'openrouter' ELSE 'groq' END AS prov,
      300 + (n * 53) % 700 AS tin, 100 + (n * 29) % 400 AS tout,
      (n % 23 = 0) AS failed,
      CASE WHEN n % 10 IN (7, 8) THEN course_b WHEN n % 10 = 9 THEN NULL::uuid ELSE course_a END AS course,
      CASE WHEN n % 10 IN (7, 8) THEN 'tutor' WHEN n % 10 = 9 THEN (CASE WHEN (n / 10) % 2 = 0 THEN 'platform' ELSE 'moderation' END)
           ELSE domains[1 + (n * 7) % 20] END AS d
    FROM (VALUES (0, 200), (1, 220), (2, 260)) AS g(m, cnt), generate_series(1, g.cnt) AS n
  ) s
  CROSS JOIN LATERAL (
    SELECT CASE
      WHEN course = course_b THEN students_b[1 + n % 3]
      WHEN course IS NULL THEN NULL::uuid
      WHEN d = 'generator' THEN prof_a
      WHEN d IN ('rag', 'moderation', 'platform') THEN NULL::uuid
      ELSE students_a[4 + n % 9] END AS usr
  ) u;

  -- Los tres García (alumnos 1 a 3) casi no consumieron: sirven para repartir desde cero.
  INSERT INTO llm.ai_call_log (occurred_at, function_key, provider, model, domain, course_cohort_id,
      user_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts,
      request_id)
  SELECT now() - make_interval(hours => k), 'TUTOR', 'groq', 'llama-3.3-70b-versatile', 'tutor', course_a,
         students_a[s], true, 120, 60, round((120 * 0.02 + 60 * 0.05) / 1000.0, 8), 600, 'OK', 1,
         'demo-seed-garcia-' || s || '-' || k
  FROM generate_series(1, 3) AS s, generate_series(1, 2) AS k;

  -- Fondos declarados por el ADMIN. amount_usd es el total aportado vigente.
  INSERT INTO llm.ai_provider_funds (provider_key, amount_usd, reason, created_by, created_at) VALUES
    ('openrouter', 20.0000, 'Carga inicial', admin_id, now() - interval '40 days'),
    ('groq', 30.0000, 'Carga inicial', admin_id, now() - interval '40 days'),
    ('groq', 40.0000, 'Recarga del cuatrimestre', admin_id, now() - interval '15 days');

  -- Reparto del profesor de la comisión A: a los alumnos 4 a 11, un total por encima de lo consumido.
  INSERT INTO llm.student_ai_allocation (course_cohort_id, student_id, allocated_usd, source, reason,
      idempotency_key, created_by, created_at)
  SELECT course_a, students_a[i], ceil((coalesce(c.cost, 0) + 0.2) * 2) / 2, 'PROFESSOR_ASSIGNMENT',
         'Reparto inicial de la demo', gen_random_uuid(), prof_a, now() - interval '3 days'
  FROM generate_series(4, 11) AS i
  LEFT JOIN (SELECT user_id, sum(cost_usd) AS cost FROM llm.ai_call_log
             WHERE course_cohort_id = course_a GROUP BY user_id) c ON c.user_id = students_a[i];

  SELECT coalesce(sum(allocated_usd), 0) INTO total_alloc
  FROM llm.student_ai_allocation WHERE course_cohort_id = course_a;

  -- Bolsa de la comisión A (dos versiones) y de la B.
  INSERT INTO llm.course_ai_budget (course_cohort_id, version, total_usd, reason, created_by, created_at) VALUES
    (course_a, 1, total_alloc + 1, 'Asignación inicial del cuatrimestre', admin_id, now() - interval '20 days'),
    (course_a, 2, ceil(total_alloc) + 4, 'Ampliación de la bolsa', admin_id, now() - interval '5 days'),
    (course_b, 1, 3.0000, 'Comisión sin IA: bolsa simbólica', admin_id, now() - interval '20 days');

  RAISE NOTICE 'Control del mes en curso (cursos con IA y sin curso): % USD en % llamadas',
    (SELECT coalesce(sum(cost_usd), 0)::numeric(16,4) FROM llm.ai_call_log
      WHERE occurred_at >= month_start AND (course_ai_enabled IS NULL OR course_ai_enabled)),
    (SELECT count(*) FROM llm.ai_call_log
      WHERE occurred_at >= month_start AND (course_ai_enabled IS NULL OR course_ai_enabled));
END
$seed$;
