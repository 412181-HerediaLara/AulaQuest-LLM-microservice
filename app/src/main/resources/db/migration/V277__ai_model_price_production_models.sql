-- Precios de lista de los modelos que produccion usa y que no tenian fila en llm.ai_model_price.
-- Sin precio, el consumo de IA guardaba cost_usd NULL (o cero en el calculo legacy) y el costo que ve el
-- ADMIN no era real: noviembre de 2026 mostraba 1.337 llamadas y ~7M de tokens por US$ 0,01.
--
-- Solo hacia adelante: effective_from = now(), asi que las llamadas ya registradas no se recalculan.
-- Solo datos (sin DDL) y sin tocar filas existentes: la guarda NOT EXISTS por (provider, model) deja
-- intacto cualquier precio que un entorno ya tenga cargado para ese modelo, y hace que repetir el
-- INSERT no duplique filas.
--
-- provider = clave del deployment tal cual la guarda llm.ai_call_log.provider;
-- model    = model_id tal cual lo guarda llm.ai_call_log.model.
-- Precios en USD cada 1000 tokens (precio publico por millon / 1000), leidos el 2026-11-16:
--
--  deepseek-v4.1-flash         USD 0.30 / 1.20 por 1M  OpenCode Zen  https://opencode.ai/docs/zen
--      (en OpenCode Go vale la mitad fuera de hora pico; la tabla admite un solo precio y se carga
--      el de lista, que es tambien el de hora pico: https://opencode.ai/docs/go)
--  qwen3.8-flash               USD 0.15 / 0.47 por 1M  OpenCode Zen  https://opencode.ai/docs/zen
--  muse-spark-1.3-contributor  USD 0.10 / 0.20 por 1M  OpenCode Go   https://opencode.ai/docs/go
--      (pago con descuento a cambio de entrenar con los datos; no es un modelo gratuito)
--  deepseek-v4.1-flash-free    gratuito en OpenCode Zen              https://opencode.ai/docs/zen
--      (fila 0 / 0 explicita: es gratis, no "sin precio")
--  qwen/qwen3.8-27b            USD 0.80 / 4.00 por 1M  Groq
--      https://console.groq.com/docs/model/qwen/qwen3.8-27b
--      (las llamadas que salen por openrouter.ai comparten provider y model: se valuan a precio Groq)
--  gemini-3.5-flash-lite       USD 0.30 / 2.50 por 1M  Gemini API, nivel pago Standard
--      https://ai.google.dev/gemini-api/docs/pricing
--
-- Ningun precio contempla tokens cacheados: la tabla no los modela.
-- onnx-local / multilingual-e5-base queda afuera: el codigo ya lo trata como computo local no facturable.

INSERT INTO llm.ai_model_price (provider, model, usd_per_1k_input, usd_per_1k_output, effective_from)
SELECT v.provider, v.model, v.usd_per_1k_input, v.usd_per_1k_output, now()
FROM (VALUES
  ('openai-compatible', 'deepseek-v4.1-flash',        0.000300, 0.001200),
  ('openai-compatible', 'qwen3.8-flash',              0.000150, 0.000470),
  ('openai-compatible', 'muse-spark-1.3-contributor', 0.000100, 0.000200),
  ('openai-compatible', 'deepseek-v4.1-flash-free',   0.000000, 0.000000),
  ('openai-compatible', 'qwen/qwen3.8-27b',           0.000800, 0.004000),
  ('gemini',            'gemini-3.5-flash-lite',      0.000300, 0.002500)
) AS v(provider, model, usd_per_1k_input, usd_per_1k_output)
WHERE NOT EXISTS (
  SELECT 1 FROM llm.ai_model_price p
  WHERE p.provider = v.provider AND p.model = v.model);
