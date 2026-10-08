-- LLM-EP09-H08 (Taiga #3999): suite de benchmarking offline del motor RAG.
-- Mide recall@3, comportamiento de abstención y aislamiento entre cohortes sobre
-- un set de consultas de prueba etiquetadas. Las tablas caen en el esquema `llm`
-- (flyway.default-schema), por eso no llevan prefijo, igual que V56/V70.
CREATE TABLE IF NOT EXISTS rag_benchmark_cases (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  query_text TEXT NOT NULL,
  expected_document_id UUID,
  expected_document_name VARCHAR(255),
  expected_page_number INT,
  expect_abstention BOOLEAN NOT NULL DEFAULT FALSE,
  active BOOLEAN NOT NULL DEFAULT TRUE,
  created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
  -- Replica la invariante del dominio: o se espera una fuente, o la pregunta
  -- busca forzar una abstención.
  CONSTRAINT rag_benchmark_cases_expectation_check CHECK (
    expect_abstention
    OR expected_document_id IS NOT NULL
    OR expected_document_name IS NOT NULL
  )
);

CREATE INDEX IF NOT EXISTS idx_rag_bm_cases_cohort
  ON rag_benchmark_cases (course_cohort_id)
  WHERE active = TRUE;

-- Un mismo texto de consulta no se repite dentro de una cohorte: evita cargar
-- dos veces el mismo caso de prueba (#3999, mejora de la auditoría).
CREATE UNIQUE INDEX IF NOT EXISTS idx_rag_bm_cases_cohort_query
  ON rag_benchmark_cases (course_cohort_id, query_text);

-- Encabezado agregado de una corrida de evaluación.
CREATE TABLE IF NOT EXISTS rag_benchmark_runs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  executed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
  total_cases INT NOT NULL,
  successful_cases INT NOT NULL,
  recall_at_3 NUMERIC(5, 4) NOT NULL,
  citation_rate NUMERIC(5, 4) NOT NULL,
  abstention_rate NUMERIC(5, 4) NOT NULL,
  cross_cohort_violations INT NOT NULL DEFAULT 0,
  kpi_achieved BOOLEAN NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_rag_bm_runs_cohort
  ON rag_benchmark_runs (course_cohort_id, executed_at DESC);

-- Detalle por caso evaluado dentro de una corrida.
CREATE TABLE IF NOT EXISTS rag_benchmark_case_results (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  run_id UUID NOT NULL REFERENCES rag_benchmark_runs (id) ON DELETE CASCADE,
  case_id UUID NOT NULL,
  query_text TEXT NOT NULL,
  success BOOLEAN NOT NULL,
  rank_found INT NOT NULL,
  abstained BOOLEAN NOT NULL,
  cross_cohort_violation BOOLEAN NOT NULL DEFAULT FALSE,
  retrieved_chunk_ids UUID[],
  -- Orden del caso dentro de la corrida, para reconstruir el detalle tal como
  -- se evaluó (el orden de inserción no se puede asumir por `case_id`).
  position INT NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_rag_bm_results_run
  ON rag_benchmark_case_results (run_id);
