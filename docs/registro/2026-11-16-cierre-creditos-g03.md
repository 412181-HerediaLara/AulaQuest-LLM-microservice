# Cierre G03 de Créditos V1/V2: retenciones EXPOSED, MANAGED fail-closed y checkpoint

Fecha: 2026-11-16. `llm-service.openapi.yaml` 4.86.0 y `credit-economy.openapi.json` 0.8.0, ambos aditivos. Sin migración. Surge de los hallazgos P1-1, P1-3, P2-1, P2-3 y P2-4 de la auditoría backend de cierre de Créditos del 2026-11-16. Entra en la PR #506.

## Lectura de retenciones EXPOSED (P1-1)

- **Brecha.** La resolución administrativa de #457 (`POST /courses/{c}/ai-budget/exposures/{operation_id}/resolutions`, 4.72.0) exige `operation_id` y `expected_generation`. Ninguna ruta los devolvía, así que operar la resolución exigía consultar la base a mano. Cada retención sin resolver además bloquea `drained` y, con eso, la activación MANAGED de la cohorte.
- **Decisión.** Se agrega `GET /courses/{c}/ai-budget/exposures?limit=` (1–200, default 50). Exige la misma autoridad que la resolución: ADMIN humano, `llm.budget-admin.write` y la organización afirmada por el Gateway.
  - **Qué devuelve.** Las operaciones `PROVIDER_COST` en estado `EXPOSED` de la cohorte, las más antiguas primero, con `total` y los campos que pide la resolución.
  - **`blocked_by`.** Usa los mismos motivos que los 409 de la resolución: `IN_FLIGHT`, `USAGE_KNOWN` y `NOT_EXPOSED`.
  - **Aislamiento.** Filtra por la organización dueña de la cuenta: otra organización recibe una lista vacía y sin organización afirmada responde 404.
  - **Efecto sobre el tráfico.** Es una sola sentencia sin locks, así que no bloquea despachos ni resoluciones.
- **Lo que no cambia.** La resolución, sus reglas, su idempotencia y su auditoría siguen como estaban. La única decisión admitida sigue siendo `INSTITUTIONAL_LOSS`.
- **Operativa.**
  1. El ADMIN lista las retenciones.
  2. Si `resolvable=true`, envía `expected_generation` a la resolución, con motivo, `evidence_reference` (ticket o acta) e `Idempotency-Key`.
  3. Si sale `IN_FLIGHT`, reintenta después del `lease_expires_at`. Si sale `USAGE_KNOWN`, no corresponde asumir la pérdida: la evidencia se liquida.
  4. Después de resolver todas, `GET /v2/…/economy/activation` vuelve a dar `drained=true`.

## MANAGED fail-closed (P1-3)

- **Riesgo.** El gateway decidía la admisión monetaria solo con la configuración (`llm.gateway.economy.individual.mode=ENFORCE` y la lista `activation.cohorts`). Si una cohorte que ya estaba en MANAGED salía de esa lista, por ejemplo por un redeploy con la economía en OFF, Tutor, RAG y el asistente despachaban sin reserva ni débito. Eso rompe la procedencia de lotes.
- **Decisión.** `IndividualBudgetInvocation` lee el modo persistido (`credit_economy_cohorts.mode`) solo cuando la configuración no exige ENFORCE para la cohorte.
  - **MANAGED fuera de ENFORCE.** Una cohorte MANAGED en esa situación queda protegida y el despacho se rechaza antes de llamar al proveedor: 503 con `error=ai_pricing_unavailable`, más la métrica `llm.gateway.economy.managed.unenforced{reason=MANAGED}` y un log WARN con la cohorte.
  - **Modo ilegible.** Si no se puede leer el modo, el despacho también se rechaza: 503 `dependency_unavailable`, métrica con `reason=UNKNOWN`.
  - **Readiness.** En `GET …/economy/activation`, `configured=false` sobre una cohorte MANAGED es la señal operativa del problema.
- **Lo que no cambia.**
  - Las cohortes TRACKING o sin checkpoint conservan exactamente el comportamiento V1, incluido despachar sin admisión fuera de ENFORCE.
  - Una cohorte MANAGED dentro de ENFORCE no hace ninguna lectura adicional.
  - No se reabre el despacho automáticamente: se restituye la configuración ENFORCE.
- **Recorridos RAG y de agente.** `MultidomainBudgetGate` solo protegía los recorridos de `llm.gateway.economy.multidomain.flows`, que por defecto está vacía. En una cohorte MANAGED, el chat RAG, el chat del agente y las menciones de un alumno despachaban con la clave del sistema sin reserva ni débito, registrando solo el hecho físico. Era un bypass real de la economía MANAGED.
  - **Corrección.** Fuera de la selección, el gate consulta `IndividualBudgetInvocation.managed`. Si la cohorte es MANAGED, o su modo no se puede leer, el recorrido pasa por la admisión canónica: con la cohorte en ENFORCE y bindings de precio para `EMBEDDING`/`TUTOR`, cobra en Créditos; si no, responde 503 y no despacha.
  - **Identidad.** El chat RAG protegido exige además la identidad delegada de Practice (`llm.rag.trusted-service`) y alumno activo.
  - **Lo que no cambia.** En V1 (TRACKING o sin checkpoint), un recorrido fuera de la selección sigue sin admisión, como antes. La consulta del docente (`institutional`) y las menciones de un docente siguen como costo institucional, sin cargo a un alumno.
- **Limitaciones operativas restantes.**
  - Para que RAG y agente funcionen en una cohorte MANAGED hacen falta la cohorte en ENFORCE y bindings de precio para `EMBEDDING`/`TUTOR`; sin eso responden 503.
  - En V1 ENFORCE, un recorrido fuera de `flows` sigue consumiendo sin débito al alumno (regla V1 vigente, no tocada).
  - El costo institucional del docente no se imputa a ninguna partida.
  - Los bindings de precio son estáticos: cambiar el modelo exige redeploy.

## Checkpoint sin 500 (P2-1)

- **Brecha.** `llm.credit_import_cohort` (V202) rechaza con SQLSTATE 23514 un checkpoint con otra referencia o sin la proyección de la organización. `CreditEconomyAdvice` lo convertía en 500 `credit_internal_error`.
- **Decisión.**
  - **Prevalidación.** `JdbcCreditProvenanceAdapter` verifica las mismas precondiciones, en la misma transacción y antes de llamar a la función.
  - **Otra referencia u otra organización.** Responde 409 `credit_checkpoint_conflict`.
  - **Sin proyección de organización.** Responde 409 `credit_checkpoint_organization_unverified`. Se reintenta cuando Cursos publica la organización de la cohorte.
  - **Carrera.** Si dos checkpoints concurrentes llegan a la base, la violación de chequeo (23514) responde 409 `credit_state_conflict`. Cualquier otra violación de integridad sigue siendo 500.
  - **Replay.** La misma referencia sigue siendo replay.

## Claves personales y cotización (P2-3, sin cambio de modelo)

La regla vigente del código (`GatewayPhysicalAccounting`, commit `5cdf75c25`) depende del scope de la clave:

- **Clave propia del alumno (scope `STUDENT`).** No se cotiza ni reserva Créditos: solo se registra el hecho físico.
- **Clave personal del docente (scope `USER`).** Se cotiza y debita del saldo del alumno como un despacho del sistema. Sin binding de precio para esa credencial, en ENFORCE responde 503 `ai_pricing_unavailable`. En V2 esa clave puede respaldar un aporte a la bolsa.

El comentario del código decía que la clave del docente "la paga su dueño"; se corrigió el comentario, no el comportamiento. `creditos-estudiantes.md` decía en el handoff del 2026-10-27 que "una key personal paga sus intentos". Ahora aclara que eso aplica solo a la clave del alumno. Cambiar la regla es una decisión de producto pendiente y no se toma en este cambio.

## Documentos

- `docs/contracts/credit-economy-authorization.md`: permisos de la lectura EXPOSED, errores del checkpoint y regla fail-closed.
- `docs/contracts/equipos/creditos-estudiantes.md`: sección de cierre con:
  - la diferencia entre la bolsa V1 y los aportes V2;
  - las respuestas efectivas por pantalla;
  - la operativa de retenciones;
  - la regla de claves.

## Pruebas

- **`ProviderCostExposureResolutionIT` (Postgres real).**
  - **Contenido de la lista.** Muestra la generación que acepta la resolución y la retención que esta libera; la operación sale de la lista una vez resuelta.
  - **Estados.** Lease vigente y request abierta dan `IN_FLIGHT`; un intento autorizado sin evidencia, `IN_FLIGHT`; un usage reportado, `USAGE_KNOWN`.
  - **Aislamiento y orden.** Aislamiento por organización y por cohorte; paginado con las más antiguas primero.
  - **HTTP.** Respuesta 200 con todos los campos; lista vacía para otra organización; 404 sin organización; 422 con `limit` inválido; 401 sin principal humano.
- **`IndividualBudgetInvocationTest`.**
  - MANAGED fuera de ENFORCE se rechaza sin cotizar, reservar ni ejecutar.
  - Un modo ilegible da `dependency_unavailable`.
  - TRACKING conserva V1.
  - MANAGED dentro de ENFORCE no relee el modo.
  - Sin cohorte o sin lector, nunca es MANAGED.
- **Checkpoint.**
  - `CreditProvenanceIT`: conflictos con nombre, replay y lector de modo.
  - `ManagedCreditHttpTest`: 409 con `code` propio.
  - `CreditEconomyExceptionAdviceTest`: 23514 da 409 y cualquier otra integridad, 500.
- **`MultidomainBudgetGateTest`.** En MANAGED, todo recorrido pasa por la admisión aunque no esté seleccionado, y un rechazo no despacha. Sin configuración y fuera de MANAGED se conserva V1, consultando solo el modo.
- **Contrato y rutas.** `ExposureResolutionServiceTest`, `OpenApiContractTest` (4.86.0) y la matriz `develop-route-roles.tsv`.
