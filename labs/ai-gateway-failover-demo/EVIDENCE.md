# Evidencia local — #4925

Validación realizada con PostgreSQL Docker, fake Node en `127.0.0.1:9090`, `llm-service` host con perfil `local-demo`, Nginx Docker `:8080` y Angular `:4200`.

| Escenario | Acción | Resultado observado | Evidencia técnica |
|---|---|---|---|
| A success | A=success | A `OK`, intento 1; B/C no llamados | gateway calls + contador fake |
| A → B | A=500, B=success | A `PROVIDER_ERROR`, B `OK`, intento 2 | gateway calls + contador fake |
| A → B → C | A=500, B=429, C=success | C `OK`, intento 3 | gateway calls + contador fake |
| All fail | A=500, B=429, C=503 | tres `PROVIDER_ERROR`; TUTOR devolvió estado controlado `unavailable` | gateway calls |
| Timeout | A delay 3200 ms | A `TIMEOUT` ~2500 ms; el deadline TUTOR no dejó presupuesto para B | gateway calls + contador fake |
| Breaker OPEN | fallos reales de A y nueva interacción | A `BREAKER_OPEN`, intento 0; B `OK` | gateway calls |
| Recovery | A=success tras ventana OPEN | probe A `OK`; solicitud siguiente A `OK` | gateway calls |
| EVALUATOR | chat sobre deployment demo-a con A=500 | `EVALUATOR` `PROVIDER_ERROR`, intento 1; B/C no llamados | gateway calls + contador fake |

La pantalla Angular fue comprobada con A→B→C: RUNNING inicial y resultado final A/B FAILED, C SUCCESS; timeline y últimas llamadas coincidieron con los registros. Esto demuestra que los presets controlan el fake y que el routing/failover ocurre dentro de `llm-service`, no en la UI.
