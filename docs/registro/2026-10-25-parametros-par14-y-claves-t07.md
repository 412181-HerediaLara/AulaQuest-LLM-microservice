# PAR-14 y las claves `t07.*` mueven el código (2026-10-25)

Fecha: 2026-10-25. Rama: `feature/consumo-undeclared-providers` (desde `origin/develop` 66a26a2b2).
Responsable: Julieta Disca (Tema 07). Sin migraciones. Contratos AsyncAPI 9.17.0 y OpenAPI 4.25.1
(solo texto).

## 1. Decisión anterior

- Registro [2026-10-15 evento resultado calibración PAR-14](2026-10-15-evento-resultado-calibracion-par14.md):
  PAR-14 se evaluaba con **5 y 10 fijos** en el código (`CalibrationMetrics.MAX_MAE` y
  `MAX_INDIVIDUAL_ERROR`) y esos valores viajaban en el veredicto de cada corrida.
- Registro 2026-10-24 (catálogo de parámetros, AsyncAPI v9.14.0): llm-service **declaraba** las claves
  `t07.chat.max_messages_per_exercise` y `t07.chat.daily_queries_per_student` a Backoffice, pero ambos
  quedaban `PLANNED`: nadie leía el valor publicado, así que publicarlo no cambiaba nada.
- El tope por desafío y la cuota diaria del tutor solo se podían cambiar con una variable de entorno y
  un redeploy.

## 2. Motivo

- #275: una clave declarada que no mueve el código es una promesa vacía para Backoffice. Con las dos
  claves de chat en `READY`, un valor publicado se aplica sin redeploy.
- #291: si un ADMIN cambiaba PAR-14 en Backoffice, el veredicto de la calibración no cambiaba, y la
  pantalla de métricas explicaba un límite distinto del que decidía llm-service.

## 3. Regla vigente

| Parámetro | Fuente que manda | Respaldo |
|---|---|---|
| Tope de mensajes por desafío (`t07.chat.max_messages_per_exercise`) | Valor publicado por Backoffice, si es un entero en rango (0–1000) | `llm.tutor.max-messages-per-challenge` (15); un 0 apaga el tope |
| Cuota diaria del tutor (`t07.chat.daily_queries_per_student`) | Valor publicado, si es un entero en rango (1–10000) | `llm.tutor.daily-quota` (60) |
| Override por alumno de la cuota diaria | Siempre gana sobre lo publicado y sobre lo configurado | — |
| PAR-14 (umbral de calibración) | `{average, dimension}` publicado en `GLOBAL_CONFIGURATION_CHANGED`; `average` numérico entre 0 y 100 y `dimension` entero entre 0 y 100 | 5 y 10, con un aviso en el log por corrida |

- `catalog_version` del catálogo declarado sube a 2 por el cambio de readiness.
- El versionado es monotónico por evento: una `version` menor o igual a la guardada no reemplaza el
  valor. La caché vive en memoria y se reconstruye releyendo `administration.events` desde el principio
  al reasignarse una partición.
- Un valor inválido o fuera de rango se ignora: rige el respaldo, **nunca** un valor a medias.
- El `failure_code` de una calibración fuera de tolerancia sigue siendo `PAR14_NOT_MET`, y el mensaje
  del veredicto cita los umbrales con los que se juzgó esa corrida.

## 4. Límite conocido

El umbral de cada corrida **no se persiste**: `threshold` en `GET /calibrations/{runId}/metrics` muestra
el PAR-14 vigente al consultar. Si PAR-14 cambia después de una corrida, el límite que muestra la
pantalla para esa corrida vieja deja de coincidir con el del veredicto guardado. Resolverlo exige
guardar los umbrales en `calibration_runs` (migración) y queda pendiente de aprobación; hasta entonces
la OpenAPI lo documenta explícitamente.

## 5. Documentos corregidos

- `docs/contracts/llm-service.asyncapi.yaml` 9.17.0: historial, descripción del canal
  `administration.events` y de `ParameterValueChangedEvent` (PAR-14 no está en el catálogo `t07.*`).
- `docs/contracts/llm-service.openapi.yaml` 4.25.1 (solo texto): qué significa `threshold`.
- `docs/00-gobierno-y-evolucion/03-glosario-y-metadata.md` y `04-matriz-trazabilidad.md`: PAR-14 ya no
  es un valor fijo. Las cifras de ADR-011 se dejan como registro histórico de la decisión.

## 6. Evidencia

- Tests nuevos: `Par14ThresholdsTest` (incluye el techo 100 y `100.9` rechazado), `PublishedQuotaParametersTest`,
  `CalibrationMetricsThresholdsTest`, `CalibrationVerdictTest`, `CalibrationMetricsServiceTest`,
  `CalibrationEvaluationRunnerTest`, `ParameterEventListenerTest`, `ProductionProfileConfigurationTest`.
- `./mvnw clean verify` completo (tests + Testcontainers + Checkstyle + PMD + JaCoCo) sobre el merge con
  `develop`: ver el reporte del PR #321.
