# Elegir el modelo que genera los niveles y los casos de prueba de una rúbrica

Fecha: 2026-11-09. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/rubric-authoring-model-selection` (desde `origin/develop`). Pedido del front: `feature/admin-rubric-template-detailed-prompt`.

## Qué pasaba

- Con la IA de plataforma, el docente o el admin no elegía con qué modelo se generaban los niveles y los casos de prueba:
  regía el de la función generador (el del curso si tiene uno, si no el global).
- La calibración sí deja elegir (`deployment_id`), así que no se podía generar y calibrar con el mismo modelo a propósito.

## Regla vigente

1. **`deployment_id` optativo** (uuid) en `RubricAssistInput`, para `preflights` y `proposals` del curso y del admin.
   Sin él, todo igual que antes.
2. **Quién puede elegir qué.**
   - Curso: uno de los `items` de `GET /courses/{courseId}/calibration-models` (opción A del plan: sin ruta nueva).
     Es el mismo criterio que ya aplican las confirmaciones del curso (`CalibrationModelChoicesService.choices`).
   - Admin: un candidato vigente de la plataforma, la misma validación que `POST /admin/institutional-calibration/runs`.
   - Si no está entre ellos: 422 `VALIDATION_INVALID_VALUE` en `deployment_id`, antes de gastar presupuesto ni encolar.
3. **Mismo modelo en la validación previa y en la propuesta.** El modelo entra en la huella (`fingerprint`) de la validación previa:
   si cambia entre una y otra, la propuesta responde 409 `AUTHORING_PREFLIGHT_REQUIRED`.
4. **Idempotencia.** El modelo viaja en la entrada del trabajo, que es lo que se hashea (`request_hash`): la misma `Idempotency-Key`
   con otro modelo es otro pedido y da 409 (`IdempotencyKeyReusedException`). Con la misma entrada devuelve el trabajo ya encolado.
5. **Ejecución.** `GatewayEvaluatorAuthoringModel` usa el despliegue elegido sin consultar la asignación del generador, pero la
   llamada sigue yendo por el AI Gateway (`GatewayExecutor`: presupuesto, breaker, timeout, reintentos y uso). Si el despliegue ya
   no existe cuando corre el trabajo, la llamada falla (`AUTHORING_FAILED` tras los reintentos del worker) y no cae en otro modelo.
6. **El modelo elegido solo genera.** Las notas de referencia de cada caso las sigue poniendo el evaluador del curso (`ProposedCaseScorer`),
   porque la calibración compara contra esa nota.

## Decisiones

- **Sin migración.** `deploymentId` viaja dentro de la columna `input JSONB` de `llm.evaluator_authoring_jobs` (V171). Se omite del JSON
  cuando es `null` (`@JsonInclude(NON_NULL)`): los trabajos ya encolados se leen sin la clave y las huellas y hashes de los pedidos sin
  modelo no cambian.
- El modelo elegido llega a `GatewayEvaluatorAuthoringModel` por `AuthoringModelScope` (un alcance por hilo, como `AiCallScope`), que abren
  `RubricPreflightTask` y `RubricBundleTask` solo alrededor de sus llamadas de generación. Así no cambia la firma de `EvaluatorAuthoringModelPort`.
- Contrato: `llm-service.openapi.yaml` 4.65.0, solo aditivo. `ATTEMPT_CLOSED` no se toca.

## Pendiente de Lucas

- **De dónde salen las opciones del admin.** Se validó contra los candidatos vigentes de la plataforma (igual que la calibración institucional);
  el front puede listarlos con `GET /admin/evaluator-models`. Si se prefiere otro origen (por ejemplo ofrecer también el evaluador en uso),
  hay que ampliar la validación del admin.
- El plan decía «solo candidatos vigentes»; en el curso se aceptan los mismos que lista `calibration-models` (modelo del curso, evaluador en
  uso y candidatos) para que el front nunca ofrezca un modelo que el back rechaza.
- El costo se imputa por el AI Gateway como cualquier llamada de la función generador (`llm.platform-ai` en el admin, presupuesto del curso en el curso);
  no se agregó un presupuesto por modelo.
