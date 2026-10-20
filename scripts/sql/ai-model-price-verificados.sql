-- Precios por modelo para llm.ai_model_price (consumo de IA, doc 08 · "Costo exacto").
--
-- No es una migración: los precios son datos que confirma el dueño del costo de IA y se cargan con un
-- INSERT (ver ep-09/medicion-costo-embeddings-y-vista-kmrr.md, "Pendiente"). Solo trae precios con fuente
-- verificada en el repo; un modelo usado que no esté acá registra costo 0 y deja un WARN
-- "Modelo sin precio" en el log del llm-service.
--
-- Uso:   psql -h <host> -U <usuario> -d llm -f scripts/sql/ai-model-price-verificados.sql
-- Es idempotente: repetirlo no duplica filas. Un precio nuevo es otra fila con su effective_from;
-- las llamadas ya registradas no se recalculan.
--
-- provider = clave del deployment (Groq se registra como "openai-compatible");
-- model    = model_id del deployment, tal cual lo guarda llm.ai_call_log.model.
-- Precios en USD cada 1000 tokens (precio por millón / 1000).

INSERT INTO llm.ai_model_price (provider, model, usd_per_1k_input, usd_per_1k_output, effective_from)
VALUES
  -- Groq al 2026-10-03 (ep-05/medicion-modelo-real.md)
  ('openai-compatible', 'openai/gpt-oss-120b', 0.000150, 0.000600, '2026-10-03T00:00:00Z'),
  ('openai-compatible', 'openai/gpt-oss-20b',  0.000075, 0.000300, '2026-10-03T00:00:00Z'),
  ('openai-compatible', 'qwen/qwen3.8-27b',    0.000800, 0.004000, '2026-10-03T00:00:00Z'),
  -- Google al 2026-10-13 (ep-09/medicion-costo-embeddings-y-vista-kmrr.md); embeddings: sin salida
  ('gemini', 'gemini-embedding-001', 0.000150, 0.000000, '2026-10-13T00:00:00Z')
ON CONFLICT (provider, model, effective_from) DO NOTHING;

-- Los chats de anthropic y gemini se eligen en runtime (descubrimiento del proveedor), así que su
-- precio no puede venir del repo. Esta consulta lista los desplegados, para cargar su precio oficial:
SELECT provider_key, model_id, state
FROM llm.model_deployments
WHERE provider_key IN ('anthropic', 'gemini')
ORDER BY 1, 2;

-- Control: modelos usados que siguen sin precio (deben quedar solo fake y onnx-local).
SELECT DISTINCT l.provider, l.model
FROM llm.ai_call_log l
WHERE NOT EXISTS (
  SELECT 1 FROM llm.ai_model_price p WHERE p.provider = l.provider AND p.model = l.model)
ORDER BY 1, 2;
