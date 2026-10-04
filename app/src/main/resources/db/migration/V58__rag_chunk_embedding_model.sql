-- LLM-EP09-H03 (Taiga #3949): qué modelo generó el vector de cada fragmento. Vectores de modelos
-- distintos no son comparables (ADR-023): la búsqueda solo usa los del modelo activo y el worker de
-- reindexado (#3948) reembebe el resto.
-- Valor: "{provider_key}:{model_id}" del despliegue que lo generó (VARCHAR(256): provider_key 64 +
-- ':' + model_id 160). NULL = modelo desconocido (filas previas a esta migración) o fragmento
-- pendiente de embedding: el worker los toma igual.
-- Riesgo de despliegue: mientras el worker (llm.rag.reindex.enabled) no las reembebe, las filas con
-- NULL no aparecen en la búsqueda, así que el material ya indexado no responde hasta terminar el reindexado.
ALTER TABLE rag_chunks ADD COLUMN embedding_model VARCHAR(256);

-- El índice vectorial ya existe desde V28 (rag_chunks_hnsw_idx, HNSW con vector_cosine_ops, el mismo
-- operador <=> que usa PgVectorStoreAdapter); no se recrea. Este índice sirve al filtro por modelo
-- activo de la búsqueda y a la selección de fragmentos a reindexar.
CREATE INDEX rag_chunks_embedding_model_idx ON rag_chunks (embedding_model);
