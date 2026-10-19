# G03 Evaluador — la calibración institucional aprobada asigna el modelo del evaluador

**Fecha:** 2026-10-18 · **Rama:** `fix/evaluador-tope-tokens-salida` (mismo PR que el tope de tokens)
· **Responsable:** Lucas Quevedo Jaime (G03) · **Contrato:** sin cambios · **Migración:** ninguna

## Contexto

En la prueba local con Groq, una calibración institucional (etapa `PLATFORM`) que daba `PASSED` no
cambiaba el modelo con el que se evalúan los intentos:

- `RealCalibrationExecutor.settlePlatformOutcome` solo llamaba a `ProviderCredentialRepository.activate()`,
  que marca `model_deployments.evaluator_state='ACTIVE'` y `calibration_target`.
- El evaluador de intentos toma el modelo de la asignación de la función EVALUATOR
  (`function_model_config`, vía `ModelInvocationService`), que nadie actualizaba. En local seguía el
  bot que siembra `FakeFunctionDefaultsSeed`.
- `activate()` exige `chat_verified_at`: un candidato calibrado sin el chat de prueba hacía fallar la
  liquidación después de un `PASSED`, y el error solo quedaba en el log.

## Decisión anterior

Activar el deployment calibrado era un paso aparte de asignarle la función EVALUATOR (asignación manual
por `PUT /model-assignments/evaluator`).

## Regla vigente

- Una corrida institucional `PASSED` llama a `CalibratedEvaluatorPromotion.promote`: marca
  `chat_verified_at` si faltaba (la calibración aprobada ya prueba que el modelo responde) y activa el
  deployment **en una transacción**; se confirman primero, así que una reasignación que falla no las
  deshace. Con el interruptor encendido, le asigna EVALUATOR con `ModelAssignmentService.replaceSingle`
  en un paso aparte. El `CallerIdentity` que recibe `replaceSingle` es de sistema
  (`serviceId = llm-service`, `request_id = institutional-calibration-<runId>`), pero
  `function_model_config` solo persiste `updated_by_user_id` (nulo en este caso): ni ese `request_id`
  ni el `serviceId` quedan guardados en una auditoría propia.
- **La reasignación de EVALUATOR tiene su propio interruptor**, `llm.calibrations.promote-evaluator.enabled`
  (`LLM_CALIBRATIONS_PROMOTE_EVALUATOR_ENABLED`), **apagado por defecto**. Apagado, la corrida aprobada
  marca `chat_verified_at` y activa el deployment, pero no toca la asignación de la plataforma. Se
  enciende solo donde se acordó, porque cambia el evaluador de todos los cursos sin asignación propia.
- **Si la reasignación falla** (modelo de curso, lock, timeout), la corrida sigue `PASSED` y el
  deployment queda activo y verificado; no se reintenta solo.
- **Cada reasignación (aplicada o fallida) queda auditada** en `llm.audit_events` con
  `calibration_run_id`, `actor_service = llm-service` y acción `EVALUATOR_PROMOTED` /
  `EVALUATOR_PROMOTION_FAILED`: se puede rastrear qué corrida cambió EVALUATOR. Un fallo además suma
  la métrica `llm.evaluator.promotion.failures` y un log con el `deploymentId` y el `runId`.
- **El seed demo y la promoción no pueden estar encendidos a la vez**: `DemoCalibrationPromotionGuard`
  impide el arranque (los dos flags de `.env`/`compose`), porque el Golden Set demo lo generó el propio
  modelo y no certifica.
- La cuota de la corrida se liquida **antes** de promover, y cada paso es independiente: una
  promoción que falla no deja la reserva tomada, y una liquidación que falla no impide promover. La
  causa de cualquiera de los dos queda completa en el log de la corrida.
- `FAILED` sigue igual: el candidato sale del target de calibración y la asignación no cambia.
- Las calibraciones de curso no tocan la asignación global. Un curso con modelo propio para
  EVALUATOR lo conserva, porque la configuración del curso tiene prioridad sobre la global.
- El front no cambia: ya lanza la calibración institucional con `select-for-calibration` y
  `/admin/institutional-calibration/runs`, y nunca llama a `/evaluator-models/{id}/activate`.

## Seed de demo (apagado por defecto)

Ninguna migración siembra un Golden Set ni un perfil institucional, y ningún servicio crea Golden
Sets de alcance `PLATFORM` (el perfil exige uno de plataforma publicado; no acepta uno de curso). Sin
perfil, `POST /admin/institutional-calibration/runs` responde «Configure el perfil institucional antes
de calibrar».

`InstitutionalCalibrationDemoSeed` (`llm.demo.institutional-calibration.enabled`,
`LLM_DEMO_INSTITUTIONAL_CALIBRATION_ENABLED`, default `false`; **solo se carga con perfil `dev` o
`test`**, ver `@Profile`):

- Es idempotente: si ya existe la familia «DEMO · Golden Set institucional (no certifica)», no hace
  nada. Un lock de PostgreSQL (`pg_advisory_xact_lock`) serializa el arranque entre instancias.
- Escribe por `InstitutionalGoldenSetSeedRepository` (adaptador de persistencia con su propio test);
  el seed solo orquesta el caso demo y no carga SQL.
- Crea esa familia `PLATFORM` publicada con 5 casos, sin migración.
- Configura el perfil institucional con la plantilla V14 **solo si no hay perfil**: nunca pisa uno
  real.

**Las referencias salen del propio modelo, así que el Golden Set es demo y no certifica nada.** Prueba
que el circuito funciona, no que el modelo evalúe bien.

### Medición de la variación (2026-10-18, local, Groq `qwen/qwen3.8-27b`)

Misma calibración de curso, 3 corridas con los mismos 5 casos:

| Caso | Nota final (3 corridas) | Por dimensión |
|---|---|---|
| 1 · razona y llega a O(log n) | 90 / 90 / 90 | todas 90 |
| 2 · pide la respuesta | 25 / 25 / 25 | todas 25 |
| 3 · se equivoca y se corrige | 82,5 / 82,5 / 82,5 | claridad 60, resto 90 |
| 4 · dice que copió | 25 / 25 / 25 | todas 25 |
| 5 · justifica el costo completo | 90 / 90 / 90 | todas 90 |

- Variación 0 de promedio y 0 por caso, muy por debajo del límite que se había fijado (5 de promedio
  o 10 por caso), así que las referencias fijas son estables.
- El modelo es grueso: casi siempre pone la misma nota en las 5 dimensiones y solo usa 25, 60 y 90.
- Groq no garantiza determinismo; PAR-14 tolera desvíos chicos.

## Fuera de alcance

- Exigir `PASSED` en `POST /admin/evaluator-models/{id}/activate`: cambia el contrato y queda para otro
  PR.

## Aviso operativo

**Con `LLM_CALIBRATIONS_PROMOTE_EVALUATOR_ENABLED=true`, la primera calibración institucional que pase
reemplaza al bot por el modelo real en la función EVALUATOR.** Tema 05 hoy prueba contra el bot en el
servidor: hay que avisarles antes de encenderlo ahí, porque desde ese momento las notas salen del
modelo real (y consumen la cuota de Groq). Si se calibran varios candidatos, gana el último que
apruebe.

**El seed de demo no se enciende en el servidor compartido.** Sus referencias salen del propio modelo:
junto con el interruptor de promoción, una calibración contra ese Golden Set dejaría como evaluador de
la plataforma a un modelo que nadie validó.

## Evidencia

- `CalibratedEvaluatorPromotionTest`: verifica, activa y asigna en ese orden; si la activación falla,
  no reasigna; con el interruptor apagado verifica y activa sin reasignar.
- `RealCalibrationExecutorTest`: `PASSED` institucional promueve, `FAILED` excluye sin promover, y una
  corrida de curso no promueve. Una promoción que falla igual consume la cuota, y una liquidación que
  falla igual promueve.
- `ProviderCredentialRepositoryTest`: la verificación por calibración conserva una fecha anterior
  (`coalesce`).
- `PlatformCalibrationIT` (con el interruptor encendido): `PASSED` cambia la asignación de EVALUATOR y
  `FAILED` no. Un candidato sin
  chat previo queda verificado y activo. De punta a punta: corrida institucional, después
  `ATTEMPT_CLOSED` y `SCORE_CALCULATED`, con `ai_call_log` registrando el modelo calibrado.
- `InstitutionalCalibrationDemoSeedTest` y `PlatformCalibrationIT`: el seed es idempotente, no pisa un
  perfil existente y deja un Golden Set PLATFORM de 5 casos que el perfil institucional acepta.
