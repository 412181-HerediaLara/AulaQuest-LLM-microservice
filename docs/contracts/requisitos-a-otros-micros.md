# Requisitos de entrada desde otros microservicios

> **Estado:** solicitud de contrato. Estos requisitos expresan lo que Tema 07 necesita recibir;
> no afirman que otro servicio ya lo publique o exponga. El dueño de cada dato debe confirmar el
> contrato antes de promoverlo a **Acordado**.

## Propósito

Tema 07 necesita estos datos para responder de forma pedagógica y evaluar de forma reproducible.
Este es el único documento de requisitos de entrada: cuando un dueño traiga su contrato, se
actualiza aquí y se referencia el contrato del dueño; no se crea un archivo paralelo por evento.

## Resumen por responsable

| Responsable | Tema 07 necesita | Canal propuesto | Estado |
|---|---|---|---|
| `practice-service` | Publicación de práctica, inicio/cierre de intento y contexto para invocar al tutor. | Kafka y HTTP hacia Tema 07. | Propuesto. |
| `courses-service` | Pertenencia docente activa de una cohorte. | HTTP desde Tema 07. | Propuesto. |
| `courses-service` | Aviso de archivo/cierre de cohorte para cancelar o resolver pendientes. | Kafka hacia Tema 07. | Pendiente de diseño del dueño. |
| `courses-service` | Catálogo de cohortes y desafíos calibrables (sincronización completa e incremental). | HTTP desde Tema 07. | Propuesto: ver RQ-CS-03. |
| `admin-service` | No aporta datos de dominio: consume la API de administración de Tema 07 con identidad delegada. | HTTP hacia Tema 07. | Propuesto en OpenAPI. |
| `challenges-service` | Ninguno directo. Practice es el dueño del ciclo de práctica e intento. | No aplica. | Decisión vigente. |
| `market-service` (T09) | Oferta de Créditos de IA, identidad de orden/comprador y evidencia de cobro, cierre y adjudicación. | Por acordar (ver D). | Sin contrato: propuesta de Tema 07. |
| `accounting-service` (T08) | Evidencia consultable del hold confirmado y compensación de un cobro sin entrega. | Indirecto vía Mercado (ver D). | Sin contrato: falta operación de compensación. |
| Gateway / Identity (T01) | Identidad técnica de Mercado hacia Tema 07 y alta de las capacidades `llm.funding-*`. | Catálogo de permisos y `needs`/`offers`. | Sin alta. |

## A. Requisitos a `practice-service`

Tema 07 evalúa el uso pedagógico del tutor de IA. Para hacerlo de forma reproducible necesita
conocer tres hechos del ciclo de vida de una práctica: cuándo se publicó, cuándo comienza el primer
intento y cuándo ese intento se cerró.

```mermaid
sequenceDiagram
    participant P as practice-service
    participant K as Kafka
    participant L as llm-service

    P->>K: PRACTICE_PUBLISHED
    K->>L: asignar calibración activa a challenge_id
    P->>K: ATTEMPT_STARTED
    K->>L: inmovilizar calibración del primer intento
    P->>K: ATTEMPT_CLOSED
    K->>L: encolar evaluación de uso de IA
```

## Reglas aplicables a los tres eventos

- `contratos-kafka` de Notificaciones ([`KAFKA_EVENT_STANDARD.md`](KAFKA_EVENT_STANDARD.md)): envelope de seis
  campos, `event_id` UUID, `event_type`, `event_version` (exactamente `1`), `timestamp`, `producer`
  (`tema-XX-service-name`) y `payload`, en JSON plano. Todo en inglés.
- Tópico: **`llm.events`** para los tres eventos (un dominio = un tópico: lo que se dirige al dominio LLM entra
  por su tópico). Lo crea Notificaciones y todavía no existe en el broker compartido. Los `event_type` van en
  `MAYÚSCULAS_CON_GUION_BAJO`.
- `traceparent` y `X-Request-Id` viajan en headers Kafka, nunca dentro del `payload`.
- Key de partición = id del agregado: `challenge_id` para `PRACTICE_PUBLISHED` y `attempt_id` para
  `ATTEMPT_STARTED` y `ATTEMPT_CLOSED` (preserva el orden entre inicio y cierre de un mismo intento).
- Kafka entrega al menos una vez. Tema 07 deduplica por `event_id`; `practice-service` puede
  reenviar sin provocar una segunda asignación, bloqueo o evaluación.
- Un evento inválido no se procesa parcialmente: se rechaza y queda en la tabla `event_dead_letter` de
  `llm-service` (no hay tópico `.dlt`: los grupos no pueden crear tópicos), con su `event_id` y `X-Request-Id`.

## RQ-PS-01 — Práctica publicada

**Evento solicitado:** `PRACTICE_PUBLISHED`.

**Cuándo publicarlo:** cuando una práctica pasa a estado publicado y puede recibir intentos. No se
publica por cada edición de borrador ni por una visualización.

**Qué hace Tema 07 al recibirlo:** consulta la calibración activa de la cohorte y crea la
asignación `challenge_id → calibrationRunId`. Si no hay calibración activa, registra que la práctica
no tiene evaluación disponible; no bloquea ni altera la publicación de la práctica.

| Campo en `payload` | Tipo | Obligatorio | Motivo |
|---|---|---:|---|
| `challenge_id` | UUID | Sí | Identifica la práctica/desafío al que se asigna la calibración. |
| `course_cohort_id` | UUID | Sí | Ubica la práctica en la cohorte cuya calibración aplica. |
| `published_at` | date-time | Sí | Audita cuándo quedó disponible. |
| `publicationVersion` | entero o string inmutable | Sí | Distingue una publicación nueva de una retransmisión o edición posterior. |

**No necesitamos en este evento:** solución esperada, entrega del alumno, transcripción ni score.

## RQ-PS-02 — Primer intento iniciado

**Evento solicitado:** `ATTEMPT_STARTED`.

**Cuándo publicarlo:** exactamente al crear o iniciar el primer intento real del alumno. No se
repite para reintentos de guardado dentro del mismo intento.

**Qué hace Tema 07 al recibirlo:** inmoviliza la calibración ya asignada a `challenge_id`. Una
recalibración posterior podrá aplicarse a prácticas sin intentos, pero no modifica la regla usada
por este intento ni por la práctica ya bloqueada.

| Campo en `payload` | Tipo | Obligatorio | Motivo |
|---|---|---:|---|
| `attempt_id` | UUID | Sí | Identifica el primer intento que bloqueó la asignación. |
| `challenge_id` | UUID | Sí | Encuentra la asignación de calibración a inmovilizar. |
| `course_cohort_id` | UUID | Sí | Verifica que práctica e intento pertenecen a la misma cohorte. |
| `learner_id` | UUID | Sí | Trazabilidad de la evaluación posterior; no se usa en Golden Set. |
| `started_at` | date-time | Sí | Auditoría y resolución de eventos fuera de orden. |

## RQ-PS-03 — Intento cerrado

**Evento solicitado:** `ATTEMPT_CLOSED`.

**Cuándo publicarlo:** una vez que el intento ya no admite cambios. Es el disparador de la
evaluación asíncrona. El alumno no espera el score para recibir el resultado normal de su entrega.

**Qué hace Tema 07 al recibirlo:** recupera la calibración inmovilizada, encola la evaluación del
uso del tutor y posteriormente publica `SCORE_CALCULATED` o
`SCORE_DEFERRED` para `practice-service`.

| Campo en `payload` | Tipo | Obligatorio | Motivo |
|---|---|---:|---|
| `attempt_id` | UUID | Sí | Idempotencia y vínculo con el resultado emitido. |
| `challenge_id` | UUID | Sí | Recupera asignación y calibración inmovilizada. |
| `course_cohort_id` | UUID | Sí | Aísla la evaluación por cohorte. |
| `learner_id` | UUID | Sí | Vínculo académico y trazabilidad restringida. |
| `closedAt` | date-time | Sí | Orden, auditoría y SLA. |
| `tutorTranscript` | arreglo de mensajes ordenados | Sí | Evidencia completa para evaluar el uso pedagógico del tutor. |
| `challengeContext` | objeto | Sí | Contexto mínimo del desafío para interpretar la conversación. |

`tutorTranscript` debe conservar el orden, el rol de cada mensaje y contenido suficiente para la
evaluación. No debe incluir secretos, tokens, ni PII que no sea necesaria. Tema 07 no incorpora
esta transcripción a un Golden Set sin anonimización y aprobación docente.

### Invocación HTTP del tutor

`practice-service` invoca `POST /api/llm/tutor/interactions` a través del Gateway. El schema de
la petición y la respuesta está en [llm-service.openapi.yaml](llm-service.openapi.yaml); este
documento solo fija qué información debe poder aportar Practice.

| Dato | Obligatorio | Tratamiento en Tema 07 |
|---|---:|---|
| `attempt_id`, `challenge_id`, `course_cohort_id` | Sí | Contexto y trazabilidad de la interacción. |
| Mensaje actual del alumno | Sí | Entrada a la respuesta pedagógica. |
| Nivel de riesgo o contexto pedagógico permitido | Sí | Aplica la política del tutor. |
| `expected_solution` | Sí cuando exista solución | Solo memoria del guardarraíl anti-fuga; no prompt, log, persistencia, respuesta ni evento. |

El contrato M2M no debe transportar secretos del proveedor ni suplantar la identidad del alumno.
La identidad delegada llega en headers inyectados por Gateway y se rige por sus reglas de borde.

## B. Requisitos a `courses-service`

### RQ-CS-01 — Autorizar a un docente por cohorte

**Consulta propuesta:** `GET /api/courses/{courseCohortId}/members/{userId}` desde Tema 07 a
través del Gateway.

**Cuándo se consulta:** antes de crear, modificar o publicar rúbricas, Golden Sets, calibraciones
o configuración de modelos vinculada a una cohorte.

| Dato de respuesta mínimo | Obligatorio | Motivo |
|---|---:|---|
| `course_cohort_id` | Sí | Corrobora el ámbito autorizado. |
| `userId` | Sí | Corrobora el sujeto delegado. |
| `role` | Sí | Determina si puede administrar recursos pedagógicos. |
| `membershipStatus` | Sí | Rechaza membresías inactivas, vencidas o removidas. |

**Respuesta esperada cuando no autoriza:** `404` si la cohorte o membresía no existe para el
solicitante, o `403` si existe pero el rol/estado no permite administrar. El dueño de Courses debe
confirmar la semántica final para no convertir una respuesta de autorización en fuga de datos.

### RQ-CS-02 — Archivo o cierre de cohorte

Tema 07 necesita una señal confiable si una cohorte se archiva o se cierra. Debe identificar al
menos `course_cohort_id`, instante y estado final para impedir nuevas calibraciones y tratar las
evaluaciones pendientes de manera auditable. El nombre del evento, su política de pendientes y si
el cierre se bloquea o se rechaza son decisiones pendientes de `courses-service`.

### RQ-CS-03 — Catálogo de cursos y desafíos calibrables

**Consultas propuestas:** `GET /api/courses/calibration-catalog` (sincronización completa o
incremental) y `GET /api/courses/calibration-catalog/{courseCohortId}` (una cohorte puntual),
ambas desde Tema 07 a través del Gateway.

**Para qué:** Tema 07 necesita saber qué cohortes y desafíos son calibrables sin descargar ni
inferir el catálogo de Courses. Courses entrega solo relación, estado y versiones — nunca
soluciones esperadas, tests ocultos, transcripciones ni contenido pedagógico sensible.

| Parámetro / campo | Tipo | Obligatorio | Motivo |
|---|---|---:|---|
| `cursor` (query, solo en la sincronización completa) | string | No | Pagina resultados grandes. |
| `size` (query) | entero 1–100 | No | Tamaño de página. |
| `updatedSince` (query) | date-time ISO-8601 | No | Sincronización incremental. |
| `course_cohort_id` | UUID | Sí | Identifica la cohorte. |
| `course_id` | UUID | Sí | Identifica el curso académico. |
| `courseState` | `ACTIVE` \| `ARCHIVED` | Sí | `ARCHIVED` bloquea nuevas activaciones/evaluaciones en Tema 07. |
| `catalogVersion` | entero | Sí | Un valor mayor reemplaza la proyección local de esa cohorte. |
| `challenges[].challengeId` | UUID | Sí | Identifica el desafío. |
| `challenges[].challengeVersion` | entero | Sí | Un valor mayor invalida la asignación de calibración anterior del desafío. |
| `challenges[].publicationState` | string | Sí | Solo `PUBLISHED` + `requiresCalibration=true` habilita una nueva asignación. |
| `challenges[].requiresCalibration` | boolean | Sí | Ver fila anterior. |
| `challenges[].calibrationScope` | string | Sí | Alcance de la calibración (p. ej. por curso). |

**Errores esperados en la consulta puntual:** `404` si la cohorte no existe, `403` si Tema 07 no
está autorizado — ambos como Problem Details.

**Estado:** propuesto por Tema 07; requiere aprobación del dueño de Courses (ruta exacta, scopes
JWT, paginación y semántica de `updatedSince`). No implementar un consumidor de este catálogo
asumiendo que ya está acordado.

## D. Requisitos comerciales de la economía de Créditos (B8)

> **Actualización 2026-11-02:** Mercado respondió con su propuesta v0.1 y G03 aceptó la dirección
> funcional (paquetes fijos, compra directa, sin subastas en v1). El contrato técnico candidato,
> todavía **no aprobado**, está en
> [mercado-b8-creditos-ia-contrato-candidato.md](equipos/mercado-b8-creditos-ia-contrato-candidato.md);
> su canal existe solo como código apagado. Lo que sigue es el relevamiento original.

**Estado:** propuesta de Tema 07, **sin acuerdo de ningún equipo**. Las capacidades financieras
internas de LLM existen y están probadas con fakes ([continuidad](../02-arquitectura-y-plataforma/economia-creditos-por-partidas.md),
[ADR-031](../00-gobierno-y-evolucion/adr/ADR-031-economia-creditos-por-partidas.md)); no hay
adaptador comercial, endpoint M2M, tópico ni scope implementado. Nada de esta sección autoriza a
implementar un consumidor o productor.

### Evidencia relevada (2026-11-01, `develop` de cada repositorio, solo lectura)

| Repositorio | Lo que existe | Lo que falta para Créditos de IA |
|---|---|---|
| `tpi-market` (`a993486`) | Saga de compra `CREATED → HOLD_REQUESTED → HOLD_GRANTED → ITEM_PROVISION_REQUESTED → ITEM_PROVISIONED → CONFIRMED`; entrega por Inventario o por `ITEM_CONFIRMED`→`ITEM_CREDITED` de Accounting; subastas con `AuctionClosed` por outbox. `ItemType` = `SHIELD`, `BOOST_XP`, `BOOST_COINS`, `LIFE`. | Tipo de oferta cuya entrega haga `llm-service`; referencia estable oferta↔cupo; comando y respuesta de entrega con LLM; evidencia de cierre de oferta (los endpoints de estado de oferta se retiraron en #337). |
| `tpi-accounting` (`90cfda8`) | Holds de monedas (`HOLD_CREATE/CONFIRM/RELEASE/EXPIRE/INCREASE`), `GET /holds/{holdId}` para conciliación (Mercado #114), `COINS_REVERSAL` solo para reversión de desafíos de Motor. | Revertir un hold **ya confirmado** de una compra cuya entrega en LLM falló. |
| `tpi-api-gateway` (`434149d`) / `tpi-users` (`c5a9a66`) | Ruteo genérico `/api/llm/**`; catálogo con `llm.budget.read`, `llm.budget.write`, `llm.budget-admin.write`, `llm.my-budget.read`. | Identidad técnica `market-service`→`llm-service` y su scope; capacidades `llm.funding-admin.write`, `llm.funding.request`, `llm.funding.approve`, `llm.funding-limits.write`, `llm.funding-backing.write`, `llm.funding-origin.read`, `llm.market-capacity.write`. |

No se encontraron issues ni PRs en esos repositorios que mencionen Créditos de IA o `llm-service`.

### RQ-MK-01 — Oferta de Créditos de IA (`market-service`)

Mercado publica una oferta (directa o subasta) cuyo ítem son Créditos de IA de **una** cohorte.
Tema 07 necesita: `offer_id` estable e inmutable (es el `offerReference` del cupo LLM),
`course_cohort_id`, `organization_id`, tipo `DIRECT_PURCHASE` o `AUCTION` y la cantidad de
Créditos por unidad en múltiplos de 10 (`CREDITS_V1`). El precio en monedas y el stock comercial
quedan en Mercado; LLM nunca los recibe ni los valida.

El docente aparta el cupo en LLM **después** de que la oferta exista: hasta entonces LLM no expone
ninguna API de cupos, porque un cupo sin oferta real comprometería financiación que solo se libera
con evidencia comercial de cierre (`canReleaseClosedOffer`).

### RQ-MK-02 — Orden y secuencia de entrega (`market-service` → `llm-service`)

Secuencia propuesta sobre la saga existente, con LLM como proveedor de la entrega:

```mermaid
sequenceDiagram
    participant M as market-service
    participant A as accounting-service
    participant L as llm-service
    M->>A: HOLD_CREATE (monedas, reversible)
    A-->>M: HOLD_CREATED
    M->>L: reservar(order_id, offer_id, student_id, cohorte, créditos)
    L-->>M: RESERVED | REJECTED(capacidad, comprador, términos)
    alt RESERVED
        M->>A: HOLD_CONFIRM (cobro)
        A-->>M: HOLD_CONFIRMED
        M->>L: entregar(order_id, evidencia = hold_id confirmado)
        L-->>M: DELIVERED (idempotente por order_id)
    else REJECTED o hold liberado/vencido/rechazado
        M->>A: HOLD_RELEASE
        M->>L: cancelar(order_id) si estaba RESERVED
    end
```

Garantías que el contrato debe fijar (invariantes de §8.4 del plan y de ADR-031):

- La reserva LLM ocurre **antes** del cobro irreversible; una deuda previa del alumno no es motivo
  de rechazo, la falta de capacidad del cupo sí.
- `order_id` es la identidad comercial única; una repetición con otros términos (comprador,
  importe, cupo) es conflicto, no otra compra. La clave de transporte puede cambiar sin duplicar.
- Una sola entrega por orden; una cancelación terminal no resucita con una confirmación tardía.
- Ante respuesta perdida, ambos lados consultan el estado por `order_id` (LLM ya conserva
  `RESERVED`, `RECONCILIATION_REQUIRED`, `DELIVERED`, `CANCELLED`); nunca se libera capacidad
  mientras se desconoce si hubo cobro.
- Canal: la plataforma prohíbe HTTP directo entre microservicios. Mercado y Accounting usan Kafka
  con comando/respuesta; se propone el mismo patrón, con nombres de tópico, eventos y payload a
  definir **por Mercado** como dueño de la saga.

### RQ-MK-03 — Cierre de oferta y adjudicación de subasta (`market-service`)

LLM libera el remanente de un cupo solo con evidencia de que la oferta cerró y de que no queda una
adjudicación pendiente. Necesita un hecho consultable o publicado con `offer_id`, estado final y,
en subastas, el único ganador (`AuctionClosed` ya existe para avisos; falta acordar que sea
evidencia financiera y su payload). Un cupo `AUCTION` representa una sola recompensa.

### RQ-AC-01 — Compensación de cobro sin entrega (`accounting-service`)

Si el hold quedó confirmado y la entrega en LLM no puede completarse (cupo congelado, cerrado o
rechazo terminal), hace falta una operación de Accounting que devuelva las monedas de esa compra
con identidad idempotente ligada a `order_id`/`hold_id`. Hoy solo existe `COINS_REVERSAL` para
desafíos. Sin esta operación, la orden queda en `RECONCILIATION_REQUIRED` en LLM y la conciliación
es manual: B8 no puede declararse completo.

### RQ-ID-01 — Identidad técnica y permisos (Gateway / Identity)

- Alta de un scope ofrecido por `llm-service` para que `market-service` ejecute reservar/entregar/
  cancelar/consultar (nombre a acordar; LLM lo agregaría a `offers` en `tpi-integration.yml` solo
  tras el acuerdo). El principal debe ser de servicio, sin usuario delegado: `Order` rechaza
  actores humanos.
- Alta en el catálogo de las capacidades humanas de [`credit-economy-authorization.md`](credit-economy-authorization.md).
  Sin esos grants el guard de las rutas v2 falla cerrado.

## C. Límites deliberados

- `admin-service` no entrega ni recibe claves de proveedores LLM: solo invoca la API de Tema 07;
  las credenciales se envían una vez como `writeOnly` y se devuelven enmascaradas.
- Tema 07 no consulta a `challenges-service` de manera directa. El contexto de desafío y el
  resultado de evaluación se intercambian con `practice-service`.
- No se solicita una copia de la base de datos, transcripciones sin filtro ni PII adicional. Cada
  requisito debe justificar su necesidad pedagógica u operativa.

## Confirmaciones necesarias de los responsables

1. ¿`challenge_id` identifica de forma estable la práctica publicada y se conserva entre eventos?
2. ¿Cuál es el estado exacto que equivale a “publicada y disponible para recibir intentos”?
3. ¿Existe `intento_iniciado`? Si no, ¿qué evento confiable ocurre antes de que un intento pueda
   quedar cerrado?
4. ¿Qué formato normalizado usa `tutorTranscript` y qué límite de tamaño admite Kafka?
5. ¿La práctica puede cambiar de cohorte o republicarse? Si sí, ¿cómo se distingue una versión de otra, si la plataforma solo acepta `event_version: 1`?
6. ¿Qué retención y reintento rigen para estos tres eventos? (`llm-service` no publica en `llm.events.DLT`: los rechazos quedan en `event_dead_letter`.)
7. Courses: ¿cuál es el endpoint, scope y semántica definitiva para validar membresía docente?
8. Courses: ¿qué evento representa archivo/cierre de cohorte y cómo deben resolverse los
   pendientes de evaluación?
9. Courses: ¿cuál es la ruta, los scopes JWT y la semántica de paginación/`updatedSince` para el
   catálogo de calibración (RQ-CS-03)?
10. Mercado: ¿acepta un tipo de oferta cuya entrega haga `llm-service`, con `offer_id` inmutable
    por cohorte y la secuencia reservar → cobrar → entregar (RQ-MK-01/02)?
11. Mercado: ¿qué tópicos, eventos y payload define para ese comando/respuesta, y qué hecho
    acredita el cierre de una oferta y la adjudicación única de una subasta (RQ-MK-03)?
12. Accounting: ¿puede ofrecer la devolución idempotente de un hold confirmado por compra
    (RQ-AC-01)? ¿Con qué identidad y quién la solicita (Mercado como dueño de la saga)?
13. Gateway/Identity: ¿qué nombre de scope y audiencia rigen `market-service`→`llm-service`, y
    cuándo se dan de alta las capacidades `llm.funding-*` y `llm.market-capacity.write` (RQ-ID-01)?
