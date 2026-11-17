# Cierre G03 de Créditos V1/V2: retenciones EXPOSED, MANAGED fail-closed y checkpoint

Fecha: 2026-11-16. `llm-service.openapi.yaml` 4.93.0 y `credit-economy.openapi.json` 0.8.0, ambos aditivos. Sin migración. Surge de los hallazgos P1-1, P1-3, P2-1, P2-3 y P2-4 de la auditoría backend de cierre de Créditos del 2026-11-16. Entra en la PR #506. La reposición de cupos de Mercado B8 (al final) publica 4.94.0 y 0.9.0, también sin migración.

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
  - **Modo ilegible.** Si no se puede leer el modo y el proceso todavía no vio la cohorte en MANAGED, rige V1, con métrica `llm.gateway.economy.mode.unreadable` y log WARN. Un MANAGED leído queda en memoria (ningún comando vuelve a TRACKING), así que una cohorte ya vista en MANAGED sigue rechazando aunque la base falle. Ver la revisión de la PR más abajo.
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
  - **Orden.** El mismo que la función: primero la proyección de la organización (también en un replay), después el checkpoint existente.
  - **Carrera.** Si otro checkpoint gana entre la verificación y la función (23514), el adapter lo reclasifica contra el ganador: misma referencia, replay; otra, `credit_checkpoint_conflict`. Cualquier otra violación de integridad sigue siendo 500; `CreditEconomyAdvice` no convierte 23514 en conflicto.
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
  - Un modo ilegible conserva V1 y cuenta la métrica.
  - TRACKING conserva V1.
  - MANAGED dentro de ENFORCE no relee el modo.
  - Sin cohorte o sin lector, nunca es MANAGED.
- **Checkpoint.**
  - `CreditProvenanceIT`: conflictos con nombre, replay y lector de modo.
  - `ManagedCreditHttpTest`: 409 con `code` propio.
  - `JdbcCreditProvenanceAdapterTest`: la carrera se reclasifica (replay o conflicto) y cualquier otra integridad sigue saliendo.
  - `CreditEconomyExceptionAdviceTest`: toda violación de integridad, incluido 23514, da 500.
- **`MultidomainBudgetGateTest`.** En MANAGED, todo recorrido pasa por la admisión aunque no esté seleccionado, y un rechazo no despacha. Sin configuración y fuera de MANAGED se conserva V1, consultando solo el modo.
- **Contrato y rutas.** `ExposureResolutionServiceTest`, `OpenApiContractTest` (4.93.0) y la matriz `develop-route-roles.tsv`.

## Revisión de la PR #506 (2026-11-16)

Cambios por los dos comentarios de revisión sobre `a4f052555`:

- **Modo ilegible.** Antes rechazaba con 503 `dependency_unavailable` toda cohorte fuera de ENFORCE, también las TRACKING y con la economía en OFF, y el Tutor grababa ese 503 en su idempotencia. Ahora rige V1 salvo para una cohorte ya vista en MANAGED.
- **Lectura por despacho.** Se mantiene una lectura por clave primaria por despacho fuera de ENFORCE. No se condiciona a `mode != OFF` ni a `llm.credits.http-enabled`: el riesgo que se cierra es justamente una cohorte MANAGED con esa configuración apagada por un redeploy. El MANAGED leído no se relee, así que en MANAGED ya no hay doble lectura.
- **23514.** Deja de mapearse en `CreditEconomyAdvice` (afectaba a los cinco controllers y escondía invariantes rotas como 409). Se clasifica solo en `JdbcCreditProvenanceAdapter.checkpoint`.
- **Orden del checkpoint.** Igual al de `credit_import_cohort`. El mensaje de `credit_checkpoint_conflict` pasa a ser neutro ("ya tiene un checkpoint distinto").
- **Listado de exposiciones.** Usa el mismo `JOIN` intento-balance que la resolución. Los intentos no facturables se registran sin `economic_operation_id`, así que hoy no había divergencia observable; ahora coinciden por construcción.
- **Key propia del alumno en MANAGED fuera de ENFORCE.** Se sigue rechazando y queda documentado: la preferencia personal se revalida al despachar y M1 puede terminar usando la clave del sistema.
- **`economies == null`.** Se quitó la rama; el lector siempre se inyecta.
- **Fuera del código.** Descripción y título de la PR desactualizados; versiones repetidas con #507 (4.83.0/4.84.0) y #509 (4.85.0–4.89.0, cuaderno del alumno); al mergear develop con ambas, nuestras entradas quedaron en 4.90.0–4.94.0; gate completo pendiente sobre el head.

## Reposición de cupos de Mercado B8 (2026-11-16)

- **Brecha.** Un cupo agotado sigue `OPEN` con `available=0`. El aprovisionamiento no redimensiona, la base impide un segundo cupo por oferta (`UNIQUE (organization_id, course_cohort_id, offer_reference)`) y un cupo `CLOSED` no se reabre. Mercado podía subir `total_stock` con su PATCH, pero sin respaldo en LLM esas unidades terminaban `REJECTED`. La regla del piloto era "un stock distinto requiere oferta nueva".
- **Decisión (pedida explícitamente para esta PR).** El paquete sigue inmutable y el cupo sigue atado a la misma oferta, pero su capacidad puede crecer con una reposición autorizada y respaldada. Las órdenes anteriores conservan su identidad y sus reservas. Un cupo cerrado no se repone.
- **Núcleo (`MarketCapacityPort.replenishCap`, `CreditMarketReplenishment`).** Es un comando propio: no reutiliza `configureCap` (semántica de total absoluto) ni pasa por `requireCapRelease` (control de liberación que hoy rechaza cambios).
  - En la transacción del journal y bajo el lock de la cohorte verifica cohorte `MANAGED`, cupo `DIRECT` de la organización y la cohorte, oferta, paquete, `OPEN` y versión, en ese orden.
  - Compromete `additional_packages × package_credits` desde los lotes de la cohorte con respaldo `ACTIVE`/`APPROVED`, igual que el aprovisionamiento: nuevos lotes del cupo con `ALLOCATION` positiva. Las entregas ya habían movido su asignación fuera del cupo, así que nada se cuenta dos veces.
  - Sube la versión del cupo en uno. Un rechazo revierte también el comando: no deja comando, lotes ni versión nueva.
  - Si no alcanza, distingue `insufficient_cohort_capacity` de `cohort_capacity_restricted` (alcanzaría solo con respaldo congelado o en revisión). Los aportes `PENDING` no son capacidad.
- **Idempotencia.** Un comando `market.cap.replenish` por identidad. `CreditCommandJournal` ahora recibe el servicio llamador:
  - **Rutas humanas:** siguen como `llm-service`, con identidad `(docente, clave)` y la misma clave de lock que antes.
  - **Mercado:** la identidad es `(servicio, replenishment_id)`. El mismo id con otro `requested_by` es `idempotency_conflict`, así que un reintento que nombra a otro docente nunca repone dos veces.
  - **Ambas:** mismo cuerpo, mismo resultado aunque el cupo haya cambiado; otro cuerpo, `idempotency_conflict`.
- **Verificación del docente relayado.** Si no tiene `llm.budget.write` en la organización, o Cursos lo rechaza (fuera de la cohorte o solo lectura): 403 `requester_not_authorized`. Si Identity o Cursos no responden: 503 `requester_unverifiable` (retryable), sin escribir nada.
- **Versión.** La cambian reposiciones, cierres y la definición del paquete. Reservas y entregas no, así que una reposición no compite con las compras; dos reposiciones con la misma versión tienen un solo ganador.
- **Rutas.**
  - Docente: `POST …/market/pools/{id}/replenishments` (`llm.budget.write`, membresía con escritura).
  - Lecturas docentes: `GET …/market/pools?limit=&offset=` y `GET …/market/pools/{id}` (`llm.budget.read`, docente activo o ADMIN de la organización). Usan la misma consulta SQL que la lectura M2M (`CreditMarketLifecycle.POSITIONS`), así que los montos no pueden divergir.
  - M2M candidata (operación 8): `POST /internal/v1/credit-market/pools/{id}/replenishments`, con autoridad propia `llm.credits.market.replenish-authority`, vacía por defecto. LLM vuelve a verificar al docente `requested_by` en Identity (`llm.budget.write` en la organización firmada) y en Cursos (membresía con escritura). No suplanta sesiones ni usa `X-Delegated-User`.
- **Pendiente con Mercado.** Aceptar el reenvío del docente, acordar y publicar el scope (candidato `llm.credit-pool.replenish`) en `tpi-system-compose`, y hacer idempotente el PATCH de `total_stock`. Hasta entonces la operación 8 responde 403 y solo funciona la ruta docente. Detalle en el contrato candidato §4.8 y §9 #8.
- **Pruebas.**
  - `CreditMarketReplenishmentIT` (PostgreSQL):
    - Ejemplo 200.000/400.000: cupo agotado tras 10 entregas que se repone en el mismo cupo y vuelve a vender, y reposición de 20 paquetes.
    - Capacidad insuficiente sin efectos parciales; aportes pendientes, congelados y en revisión.
    - Replay, conflicto de llave, versión vieja y versión que las entregas no cambian.
    - Carreras contra otra reposición, contra una compra, contra una entrega y contra un cierre.
    - `CLOSING`/`CLOSED`, orden `RESERVED` previa, otra oferta, cohorte u organización.
    - Lecturas iguales a la M2M y paginación.
  - `MarketPoolReplenishmentServiceTest`: validaciones, montos fuera de rango y clasificación de errores.
  - `MarketPoolReplenishmentHttpTest`: permisos, membresía, tenant, validación y cada `code` con su status.
  - `MarketReplenishmentChannelControllerTest`: autoridad propia, docente verificado e identidad idempotente.
  - `OpenApiContractTest` (4.94.0), `CreditEconomyContractTest` (esquemas de los DTOs) y `PersonRoutePermissionsTest`: las tres rutas docentes en la matriz `develop-route-roles.tsv` y el controller M2M entre los de solo servicio.
