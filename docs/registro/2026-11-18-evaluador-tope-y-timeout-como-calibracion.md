# Evaluador, calibración y Kafka — topes y tiempos dimensionados con datos de producción

**Fecha:** 2026-11-18 · **Rama:** `feature/calibracion-camino-1` · **Contrato:** sin cambios · **Migración:** ninguna

## Contexto

La calibración certifica una configuración y el evaluador de intentos aplicaba otra:

| | Calibración | Evaluador de intentos (antes) |
|---|---|---|
| Tope de tokens de salida | 4096 (`llm.calibration.max-output-tokens`) | 2048 (`llm.evaluation.max-output-tokens`) |
| Timeout de cada llamada | 30000 ms | 8000 ms (`llm.evaluation.timeout-ms`) |

Con 2048 tokens, 13 de 800 llamadas de `deepseek-v4.1-flash` llegaron cortadas por longitud
(`finish_reason=LENGTH`, JSON incompleto o vacío; ver `08-arnes-medicion-calibracion.md`). En el evaluador
real eso da un error de esquema, un reintento y, si falla otra vez, el intento queda diferido. Con 8 s de
timeout, un modelo que razona se corta antes de terminar. Ninguno de los dos se había medido sobre intentos
reales.

El tope de 2048 es de **salida** (lo máximo que el modelo escribe). No limita la entrada: las reglas, las
skills y la transcripción viajan por la ventana de contexto del modelo.

## Medición en producción (2026-11-18, solo lectura sobre `ai_call_log`)

`deepseek-v4.1-flash`, función EVALUATOR, 90 llamadas del 13 al 18 de noviembre (todas de dominio
`platform`, no hay intentos reales de alumnos con deepseek):

| | Valor |
|---|---|
| Tokens de salida p50 / p90 / p99 / máximo | 1081 / 2635 / 4030 / 4030 |
| Llamadas con 3900 tokens o más | 1 de 90 (el máximo estuvo a 66 del tope de 4096) |
| Cortadas en exactamente 2048 (`INVALID`) | 2 de 90 |
| Latencia p50 / p90 / p99 / máximo | 14 s / 30 s / 49 s / 49 s |
| Llamadas de más de 30 s | 9 de 90 |
| Velocidad | ~80 tokens por segundo |

El tiempo y los tokens se dimensionan juntos: a ~80 tokens por segundo, 4096 tokens tardan ~50 s y 8192
tardan ~100 s. Un timeout de 30 s corta las respuestas de más de ~2400 tokens aunque el tope sea mayor.

## Cambio

- `llm.evaluation.max-output-tokens` (`LLM_EVALUATION_MAX_OUTPUT_TOKENS`): **2048 → 8192**. Es un techo, no un
  gasto: se paga lo que el modelo escribe (promedio 1287). Deja 2x sobre el máximo observado, que importa
  porque el diseño por niveles con evidencia citada va a producir salidas más largas.
- `llm.evaluation.timeout-ms` (`LLM_EVALUATION_TIMEOUT_MS`): **8000 → 90000**. Cubre el p99 observado con
  casi el doble de margen. Con el reintento por error de esquema, el peor caso son 3 min por intento.
- Mismos valores en `application.yml`, `.env.example`, `compose.server.yaml` y en los valores por defecto del
  código (`OutputTokenCapsConfiguration`, `PracticalInferenceConfiguration`,
  `AttemptEvaluationServiceConfig`, `LangChain4jModelAdapter`).
- El corrector de prácticos hereda el tope del evaluador cuando no tiene el suyo
  (`llm.inference.practical.max-output-tokens`), así que también pasa a 8192. Su timeout máximo
  (`llm.inference.practical.max-timeout`, `PT60S`) no cambia.
- Tests que fijaban el default viejo: `EvaluationOutputCapConsistencyTest`, `LangChain4jModelAdapterPracticalTest`
  y `LangChain4jModelAdapterTest`.

### Consumidor de Kafka (`ATTEMPT_CLOSED`)

`PracticeAttemptClosedListener` evalúa dentro del hilo de consumo (`@KafkaListener` → `guard.run` →
`evaluation.evaluate`), y el repo no configuraba `max.poll.interval.ms` (5 min por defecto) ni
`max.poll.records` (500). Con evaluaciones de hasta 3 min, un lote de dos mensajes ya podía pasar los 5 min:
Kafka expulsa al consumidor del grupo y reentrega. La deduplicación evita el doble efecto, pero se repite la
llamada al modelo y el grupo se reequilibra.

- `spring.kafka.consumer.max-poll-records`: **3** (`KAFKA_CONSUMER_MAX_POLL_RECORDS`).
- `spring.kafka.consumer.properties.max.poll.interval.ms`: **1200000** (`KAFKA_CONSUMER_MAX_POLL_INTERVAL_MS`).
- Regla: `max.poll.interval.ms >= max-poll-records x 2 x llm.evaluation.timeout-ms`. Hoy 20 min contra 9 min.
  La fija `EvaluationKafkaPollConsistencyTest`, que lee los tres valores de `application.yml`.

### Calibración

- `llm.calibration.call-timeout-ms`: **30000 → 90000** (rango permitido: 1000 a 120000). Se subió por
  margen, no por un descarte medido: en producción las 9 llamadas de 30 a 49 s terminaron VALID con 30 s
  (p90 30 s, p99 49 s). Queda alineado con `llm.evaluation.timeout-ms`.
- `llm.calibration.time-budget-ms`: **600000 → 1200000**. El p95 de una calibración con 5 casos es de 5,4 min;
  con golden sets de hasta 12 casos en serie pasaría los 10 min de antes. Es una red contra corridas colgadas:
  el objetivo de 3 min se sigue midiendo en el arnés.
- `llm.calibration.max-output-tokens`: **4096 → 8192** (rango permitido: 512 a 16384). Con 4096 el máximo
  medido en producción (4030) quedó a 66 tokens del tope. Es el mismo valor que el del evaluador.
- Defaults del record `CalibrationTimingProperties` y sus tests actualizados.


## Qué no cambia

- Temperatura, semilla, repeticiones y razonamiento del evaluador: es trabajo del camino 1a (E6, "perfil de
  evaluación que viaja con la corrida").
- Tutor (512), agente (1024) y generador (8192).

## Efectos a vigilar

- Una llamada del evaluador puede tardar hasta 90 s y se reintenta una vez ante fallo de esquema: hasta 3 min
  por intento en el peor caso. El plazo de 24 h del Motor no se ve afectado.
- `lease-minutes` (10) de los reintentos diferidos sigue superando con holgura el timeout.
- Más tokens de salida pueden subir el gasto por llamada; el tope de `GatewayBudget` para EVALUATOR
  (2000 llamadas y USD 20 por día, fijo en código) no cambió.
- **Producción, sin confirmar:** el informe del 2026-11-15 indica que el servidor ya corría con 120000 ms y
  8192 tokens por variable de entorno, y también podría sobrescribir los de calibración. Estos cambios no
  pisan variables ya definidas; solo cambian los valores de arranque cuando falta la variable. Hay que
  revisar las variables reales del contenedor `llm-service` en el servidor
  (`LLM_EVALUATION_*`, `LLM_CALIBRATION_*`, `KAFKA_CONSUMER_*`).

## Evidencia

- Pruebas focalizadas (todas en verde): `EvaluationKafkaPollConsistencyTest`, `EvaluationOutputCapConsistencyTest`,
  `CalibrationTimingPropertiesTest`, `CalibrationRepetitionPropertiesTest`, `CalibrationInferencePolicy*Test`,
  `RealCalibrationExecutorTest`, `LangChain4jModelAdapter*Test`,
  `PracticalInference*Test`.
- Gate completo (`./mvnw verify`): pendiente, se corre una vez al cerrar la entrega.
