-- US #4446: cierre de la cola de ingesta RAG.
--
-- 1. payload JSONB en event_dead_letter. La US define la tabla con
--    (id, payload JSONB, error_reason). Las columnas existentes raw_value TEXT y
--    reason TEXT no se renombran ni se tocan porque DeadLetterPublisher (consumo
--    de Kafka) y sus tests siguen escribiendo y leyendo ahí. El payload es
--    aditivo y nullable: las filas anteriores siguen siendo legibles por raw_value.
ALTER TABLE event_dead_letter ADD COLUMN IF NOT EXISTS payload JSONB;

-- 2. Índice parcial para el claim. La consulta caliente del worker es
--    WHERE state = 'QUEUED' AND next_attempt_at <= now() ORDER BY next_attempt_at
--    FOR UPDATE SKIP LOCKED, y corre cada 5s. El índice general
--    (state, next_attempt_at) de V59 se ensancha con cada trabajo ya indexado
--    (una fila por versión de material, para siempre). El parcial cubre solo lo
--    pendiente, así que su tamaño depende de la cola y no del histórico.
CREATE INDEX IF NOT EXISTS rag_ingestion_jobs_queued_due_idx
    ON rag_ingestion_jobs (next_attempt_at) WHERE state = 'QUEUED';
