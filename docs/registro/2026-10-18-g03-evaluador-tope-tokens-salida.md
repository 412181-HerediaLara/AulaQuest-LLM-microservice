# G03 Evaluador — tope de tokens de salida configurable

**Fecha:** 2026-10-18 · **Rama:** `fix/evaluador-tope-tokens-salida` · **Responsable:** Lucas Quevedo Jaime (G03)
**Contrato:** sin cambios · **Migración:** ninguna

## Contexto

En la prueba local de punta a punta (calibración por API, `ATTEMPT_CLOSED` por Kafka, AI Gateway con
Groq real) el evaluador no pudo puntuar con el modelo por defecto de la plataforma
(`openai/gpt-oss-20b`). `ai_call_log` mostró `output_tokens = 512` exactos y el intento quedó
diferido con `INVALID_MODEL_RESPONSE`: el modelo de razonamiento gasta parte del tope en razonar y el
JSON del evaluador llega truncado. Con `qwen/qwen3.8-27b` (293 tokens) funcionó.

## Decisión anterior

`LangChain4jModelAdapter` fijaba `DEFAULT_MAX_OUTPUT_TOKENS = 512` para toda invocación de runtime
(TUTOR, EVALUATOR —incluido el corrector de preguntas abiertas— y GENERATOR);
`OpenAiCompatibleRequestFactory` lo manda como `max_tokens`.

## Regla vigente

- EVALUATOR usa `llm.evaluation.max-output-tokens` (`LLM_EVALUATION_MAX_OUTPUT_TOKENS`, default
  **2048**). Un valor no positivo impide arrancar el servicio.
- **La calibración usa el mismo tope**: `CalibrationInferencePolicy` lee la misma propiedad, para que
  un modelo de razonamiento no repruebe la calibración por truncarse antes que en uso real. Un test de
  consistencia (`EvaluationOutputCapConsistencyTest`) verifica que ambos bindean la misma propiedad.
- TUTOR y GENERATOR conservan 512 (no se tocan en este cambio).
- No se envía `reasoning_effort`: Groq lo admite para gpt-oss (`low`/`medium`/`high`) pero con
  valores distintos por modelo, y mandarlo a un modelo que no lo soporta rompería la llamada.

## Pendientes reportados (fuera de alcance)

- TUTOR y GENERATOR comparten el mismo riesgo con modelos de razonamiento; si se asignan a gpt-oss,
  conviene darles su propio tope.
- El presupuesto del gateway no reserva por `max_tokens`, así que subir el tope no cambia la reserva;
  sí puede subir el consumo real por llamada del evaluador.

## Evidencia

- `LangChain4jModelAdapterTest`: EVALUATOR envía el tope configurado; TUTOR y GENERATOR, 512; tope 0
  rechazado.
- `CalibrationInferencePolicyTest` y `EvaluationOutputCapConsistencyTest`: la calibración usa el mismo
  tope que el evaluador (misma propiedad).
- `OpenAiCompatibleRequestFactoryTest`: el tope viaja como `max_tokens` y no se agrega
  `reasoning_effort`.
- Gate (2026-10-18): `git diff --check` limpio, `./mvnw clean compile` OK y `./mvnw verify`
  BUILD SUCCESS (6339 unitarios y 1210 IT sin fallos, 0 violaciones de Checkstyle y PMD, cobertura
  cumplida).
