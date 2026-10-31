-- Precios por modelo para llm.ai_model_price (consumo de IA, doc 08 · "Costo exacto").
--
-- No es una migración: los precios son datos que confirma el dueño del costo de IA y se cargan con un
-- INSERT (ver ep-09/medicion-costo-embeddings-y-vista-kmrr.md, "Pendiente"). Solo trae precios con fuente
-- documentada en el repo. No incluye Gemini: su confirmación sigue pendiente en el documento citado.
-- Un modelo sin tarifa vigente deja event=ai_model_price_missing en el cálculo legacy:
-- pricing_source=PROVIDER_FALLBACK si usa configuración, MISSING si tampoco hay fallback.
-- El cero histórico legacy NO acredita gratuidad; el camino durable conserva costo NULL sin precio.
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
  -- Modelo de embeddings local (Gratuito por arquitectura)
  ('onnx-local',             'multilingual-e5-base',         0.000000, 0.000000, '2026-10-01T00:00:00Z'),
  -- Groq al 2026-10-03 (ep-05/medicion-modelo-real.md)
  ('openai-compatible', 'openai/gpt-oss-120b', 0.000150, 0.000600, '2026-10-03T00:00:00Z'),
  ('openai-compatible', 'openai/gpt-oss-20b',  0.000075, 0.000300, '2026-10-03T00:00:00Z'),
  ('openai-compatible', 'qwen/qwen3.8-27b',    0.000800, 0.004000, '2026-10-03T00:00:00Z'),
  -- Safeguard de moderación en Groq al 2026-10-23 (console.groq.com/docs/model/openai/gpt-oss-safeguard-20b):
  -- USD 0.075/M entrada y 0.30/M salida. Moderación registra el costo con su clave propia
  -- (ModerationGatewayProviders): chat, lotes de calibración y cola de re-moderación.
  ('groq-moderation',       'openai/gpt-oss-safeguard-20b', 0.000075, 0.000300, '2026-10-23T00:00:00Z'),
  ('groq-moderation-batch', 'openai/gpt-oss-safeguard-20b', 0.000075, 0.000300, '2026-10-23T00:00:00Z'),
  ('groq-moderation-queue', 'openai/gpt-oss-safeguard-20b', 0.000075, 0.000300, '2026-10-23T00:00:00Z')
ON CONFLICT (provider, model, effective_from) DO NOTHING;

-- Los chats de anthropic y gemini se eligen en runtime (descubrimiento del proveedor), así que su
-- precio no puede venir del repo. Esta consulta lista los desplegados, para cargar su precio oficial:
SELECT provider_key, model_id, state
FROM llm.model_deployments
WHERE provider_key IN ('anthropic', 'gemini')
ORDER BY 1, 2;

-- Control: modelos usados sin precio vigente AHORA (pueden incluir modelos pendientes).
-- Replica findEffective: effective_from es TIMESTAMPTZ; no existe fecha de expiración.
-- No certifica el precio a la fecha histórica de cada llamada ni recalcula filas anteriores.
SELECT DISTINCT l.provider, l.model
FROM llm.ai_call_log l
WHERE NOT EXISTS (
  SELECT 1 FROM llm.ai_model_price p
  WHERE p.provider = l.provider AND p.model = l.model
    AND p.effective_from <= CURRENT_TIMESTAMP)
ORDER BY 1, 2;
