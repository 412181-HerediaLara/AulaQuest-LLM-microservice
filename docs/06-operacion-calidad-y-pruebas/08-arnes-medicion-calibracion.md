# Arnés de medición de calibración (WS-J)

Estado: **arnés de punta a punta implementado y verificado con el proveedor falso**. Están el IT `CalibrationHarnessRunner` (cola real, `CalibrationRunWorker`, `RealCalibrationExecutor`), el checkpoint reanudable y el reporte. **Pendientes:** la corrida real (no se hizo ninguna con llamadas reales) y los dos puntos de abajo marcados como pendientes.

## Qué mide

- Meta: como mucho 1 % de calibraciones fallidas. Se demuestra con **≥ 299 corridas sin falla** (cota superior de Clopper-Pearson al 95 %). Ver `HarnessStatistics`.
- Cuenta como falla: falla técnica (timeout, 429, JSON inválido, `finish_reason`, tope de tiempo) y falso negativo por ruido (un set de ruido puro que termina rechazado).
- No cuenta: el rechazo legítimo, cuando el modelo discrepa del docente en sets TEACHER.

## Código (solo `src/test`, no cambia producción)

| Clase | Rol |
|---|---|
| `harness/HarnessStatistics` | Cota superior, mínimo de corridas |
| `harness/NoiseGoldenSetBuilder` | Set de ruido puro: referencia = mediana de corridas previas, `score_source = MODEL_ACCEPTED` |
| `harness/HarnessReportWriter` | Reporte Markdown por variante (no escribe archivos) |

## Golden sets

- 4 sets: 2 de curso y 2 de desafío, de 5 a 8 casos (D5). Los fixtures actuales tienen 3 casos.
- Sets de ruido puro: la referencia sale de 3 corridas previas del mismo modelo y variante. Miden falso negativo por ruido. No miden sesgo.
- Sets TEACHER: solo para validar el acuerdo real con el docente.

## Credencial

- Variable de entorno `OPENCODE_API_KEY` (nombre del catálogo de opencode). Nunca se imprime ni se commitea.
- Hoy la key local está en `~/.local/share/opencode/auth.json` (entrada `opencode-go`). No se lee desde el arnés.
- El arnés la guarda cifrada con `LLM_CREDENTIALS_MASTER_KEY`, solo con perfil `test`.

## Cómo correrlo

- IT gateado: `-Dharness=true`. Su nombre (`CalibrationHarnessRunner`) no entra en los patrones `*IT` ni `*Test`, así que `mvn verify` no lo levanta.
- Parámetros (`-D`): `harness.model`, `harness.variant` (`all` o `anclas=si,skills=no;...`), `harness.runs` (corridas por variante hasta completar), `harness.maxCalls`, `harness.provider` (`fake|real`), `harness.golden` (`noise|teacher`), `harness.checkpoint`, `harness.priors`, `harness.reportDir`.
- Tandas de 30 a 45 min bajo `~/.local/bin/tpi-limited`, reanudables con checkpoint en `~/wt/ws-j/.harness/checkpoint.json` (ignorado por git). Nunca en `/tmp`. Reanudar es volver a lanzar con el mismo checkpoint: cada variante sigue desde su última corrida.
- Un 429 sostenido (los reintentos agotados en 2 corridas seguidas) detiene la tanda, deja el checkpoint y escribe el motivo en el reporte.
- Estado de una corrida: `PASSED`, `FAILED_VERDICT` (la run termina `FAILED` con `PAR14_NOT_MET`) o `FAILED_TECHNICAL` (`FAILED` con cualquier otro código). Un `FAILED_VERDICT` sobre set de ruido cuenta como falso negativo.
- Las llamadas se cuentan desde `llm.ai_call_log` (el usage log en memoria del gateway no ve el camino de calibración).
- Prueba con el proveedor falso: `-Dharness.provider=fake`, con `harness.fake.noise`, `harness.fake.rateLimit`, `harness.fake.empty` y `harness.fake.length` (porcentajes) para forzar fallas.
- Con `provider=real` la credencial sale de `OPENCODE_API_KEY` y el endpoint es `https://opencode.ai/inference/go/openai/v1` con header `x-opencode-session`.

**Pendiente antes de una tanda real:**
- El set de ruido necesita 3 corridas previas del mismo modelo en `harness.priors`. Hoy el archivo se arma a mano: la API no expone las notas por caso.
- `anclas` y `skills` solo se etiquetan en el reporte: no hay todavía un interruptor que las cambie en la calibración.
- El set `teacher` usa el caso de fixture, no el golden set real de un curso.

## Presupuesto de llamadas

- Llamadas por corrida = casos × 3 repeticiones (15 con 5 casos).
- Screening: 3 modelos × con/sin anclas × con/sin skills, 20 corridas por variante; después la ganadora sin skills (20) y la final de 300.
- Tope de la etapa: 9.000 llamadas. Cuota de OpenCode Go compartida con qa-kit.

## Reporte

- Archivo: `Compartido-Mac/analisis-calibracion/harness-medicion-<fecha>.md`, generado con `HarnessReportWriter`.
- Columnas: fallas técnicas por causa, falsos negativos, cota superior, duración p50/p95 contra 3 min, llamadas, tokens.

## Qué queda manual

- Las tandas con la key, la elección del modelo y la decisión del umbral.
- No hay corrida nocturna en CI: el secreto no va a CI.
