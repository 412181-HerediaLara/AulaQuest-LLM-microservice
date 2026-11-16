# Arnés de medición de calibración (WS-J)

Estado: **paso 2 parcial**. Están implementados y probados los cálculos, el armado de golden sets de ruido y el reporte. **Falta** el IT que ejecuta el `RealCalibrationExecutor` contra un proveedor falso, el checkpoint reanudable y la corrida real. Ninguna corrida con llamadas reales se hizo.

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

## Cómo correrlo (pendiente de implementar)

- IT gateado: `-Dharness=true`, fuera de CI y fuera de Failsafe por defecto.
- Tandas de 30 a 45 min bajo `~/.local/bin/tpi-limited`, reanudables con checkpoint en `~/wt/ws-j/.harness/` (ignorado por git). Nunca en `/tmp`.
- Un 429 sostenido (3 reintentos agotados en 2 corridas seguidas) detiene la tanda y deja el checkpoint.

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
