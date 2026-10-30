# 10 — Copiloto de autoría: operación, límites y presupuesto

> **Qué cubre:** el trabajo durable que `llm-service` ejecuta cuando Prácticos pide un ChangeSet de
> archivos para un desafío. Contrato HTTP:
> [`equipos/llm-service-contrato-authoring-practicos.md`](../contracts/equipos/llm-service-contrato-authoring-practicos.md).
> Schema del resultado: [`authoring-changeset-v1.md`](../contracts/authoring-changeset-v1.md).
>
> **Estado:** implementado en `llm-service` (cola, validación, AI Gateway y límites por cohorte). La
> integración real con Prácticos queda pendiente de Cursos (`authoring_enabled`) y del alta M2M. No
> hay SSE ni WebSocket. Al llegar a un estado terminal, LLM publica `AUTHORING_CHANGESET_READY` o
> `AUTHORING_CHANGESET_FAILED` en `llm.events` (§1.1), para que Prácticos no tenga que consultar el estado.

## 1. Recorrido

```text
Profesor (front) → Prácticos (dueño del desafío y de la operación)
                 → POST durable a LLM (M2M por API Gateway)
                 → cola PostgreSQL de LLM (SKIP LOCKED + lease)
                 → AI Gateway (AUTHORING) → proveedor
                 → validación del ChangeSet → GET de Prácticos
                 → propuesta PENDING_REVIEW en Prácticos
                 → decisión del profesor: ACCEPT devuelve buffers a Monaco, nunca Git
```

Prácticos persiste primero y despacha después. El front hace polling **sólo a Prácticos**; Prácticos,
en cambio, se entera de que el pedido terminó por un evento (§1.1). Si LLM o
el Gateway están caídos, Prácticos conserva la intención y reintenta el despacho; no crea otra
operación local.

### 1.1 Aviso de estado terminal

Cuando un pedido pasa a `READY` o `FAILED` (incluido el agotamiento de intentos), LLM encola en la
misma transacción un evento en `llm.events` con Message Key `request_id`:

| Evento | Cuándo | Payload |
|---|---|---|
| `AUTHORING_CHANGESET_READY` | El ChangeSet quedó guardado y validado | `request_id`, `course_cohort_id`, `challenge_id`, `status`, `change_set_sha256` |
| `AUTHORING_CHANGESET_FAILED` | El pedido terminó sin ChangeSet | `request_id`, `course_cohort_id`, `challenge_id`, `status`, `failure_code` |

El evento es sólo un aviso: **no lleva el ChangeSet**. Prácticos lo lee una vez por HTTP y verifica
`change_set_sha256`. Un `fail` tardío sobre un pedido que ya avanzó no emite nada. Las rutas HTTP
siguen siendo la fuente de verdad y el respaldo si un evento se pierde: Prácticos conserva un barrido
lento de seguridad. Contrato: `docs/contracts/llm-service.asyncapi.yaml`
(`publishAuthoringChangeSetStatus`).

## 2. Configuración de LLM

```yaml
llm:
  authoring:
    max-output-tokens: 8192
    max-concurrent-jobs-per-cohort: 3
    operation-timeout: PT2M
    max-retries: 3
    retry-backoff-base: PT1S
    retry-backoff-max: PT30S
    retry-jitter: true
```

| Propiedad | Env | Default | Efecto |
|---|---|---|---|
| `max-output-tokens` | `LLM_AUTHORING_MAX_OUTPUT_TOKENS` | `8192` | Tope de tokens de salida de la función `AUTHORING`. Debe ser positivo. |
| `max-concurrent-jobs-per-cohort` | `LLM_AUTHORING_MAX_CONCURRENT_JOBS_PER_COHORT` | `3` | Máximo de trabajos `GENERATING` con lease válido en una cohorte. |
| `operation-timeout` | `LLM_AUTHORING_OPERATION_TIMEOUT` | `PT2M` | Tope de **cada** invocación al AI Gateway. No es el lease del trabajo. |
| `max-retries` | `LLM_AUTHORING_MAX_RETRIES` | `3` | **Intentos totales** del trabajo, incluido el inicial. No se multiplica con reintentos del Gateway. |
| `retry-backoff-base` | `LLM_AUTHORING_RETRY_BACKOFF_BASE` | `PT1S` | Base del backoff exponencial. |
| `retry-backoff-max` | `LLM_AUTHORING_RETRY_BACKOFF_MAX` | `PT30S` | Tope del backoff. |
| `retry-jitter` | `LLM_AUTHORING_RETRY_JITTER` | `true` | Suma jitter aleatorio acotado al backoff. |

El nombre `max-retries` se conserva por compatibilidad hacia atrás: su valor sigue siendo la cantidad
**total** de intentos (inicial incluido), no reintentos adicionales.

La función de modelo es `AUTHORING`; se resuelve por cohorte en
`llm.course_function_model_config` y, si no hay override, por el deployment global. No reutiliza
semánticamente `GENERATOR`: preguntas teóricas y ChangeSets son flujos distintos. Para acotar el
total de llamadas, AUTHORING no recorre la cadena de fallbacks runtime: un fallo del deployment
primario vuelve al worker durable, que decide el reintento.

`max-output-tokens` es propio de `AUTHORING` y no hereda el default de 512 de TUTOR: el ChangeSet
devuelve contenido final completo de archivos. El valor configurado se pasa como `max_tokens` del
proveedor a través de `InferenceSettings`/`ProviderInvocation`. Aun así, el límite de bytes de
Prácticos (`app.authoring.max-file-bytes`) es una **cota de validación**, no el tamaño garantizado de
generación: si el presupuesto de salida no alcanza para un archivo, el modelo debe proponer archivos
más pequeños o menos operaciones. No existe un tope artificial de 512 tokens para este flujo.

## 3. Cola durable, claim y concurrencia

- Una request nueva queda `PENDING` y responde **antes** de invocar al modelo.
- El claim usa `FOR UPDATE SKIP LOCKED` con `lease_until` y `claim_token`. Un lease vencido se puede
  recuperar; dos workers no ejecutan el mismo pedido a la vez.
- La admisión por cohorte se serializa con un advisory lock transaccional de PostgreSQL y se vuelve
  a contar dentro de esa transacción; dos claimers concurrentes no pueden ambos leer “dos de tres”.
  El claim omite las cohortes saturadas (`>= max-concurrent-jobs-per-cohort`) sin consumir intento,
  sin mutar masivamente `next_attempt_at` y sin bloquear a otras cohortes; el pedido sigue `PENDING`.
- Si el advisory lock de una cohorte está ocupado, esa cohorte se excluye en la invocación y el claim
  puede tomar otro pedido, sin reelegir la misma fila.
- La llamada al modelo ocurre **fuera** de la transacción que toma el claim.
- `operation-timeout` acota cada invocación; `lease_until` acota la exclusión entre workers. Son
  conceptos distintos y no se sustituyen entre sí.

Estados durables: `PENDING`, `GENERATING`, `READY`, `FAILED`, `EXPIRED`. Un pedido que ya consumió
sus tres intentos se marca `FAILED` antes de un nuevo claim; un lease vencido no habilita un cuarto
intento ni otra llamada al proveedor.

## 4. Reintentos

Hay **tres intentos totales** (inicial + dos reintentos). El backoff es:

```text
min(retry-backoff-base * 2^(attempt - 1), retry-backoff-max) + jitter acotado
```

Se reintenta sólo ante `timeout`, error de transporte, HTTP `429` o `5xx`.

**No** se reintenta ante:

- ChangeSet inválido o fuera de schema;
- guardarraíl o rechazo de contenido;
- presupuesto agotado;
- falta de deployment o de credencial;
- `4xx` del pedido;
- gate deshabilitado.

Al tercer intento fallido el pedido queda `FAILED` con `failure_code` seguro. El detalle no incluye
stacktraces, prompts ni respuestas crudas del proveedor.

## 5. Presupuesto y fail-closed

- El costo corre por la bolsa existente `llm.course_ai_budget` de la cohorte, a través del AI
  Gateway. **No** se crea una tabla ni una propiedad de presupuesto paralela.
- Antes de llamar al proveedor, el Gateway aplica presupuesto y disponibilidad. Sin deployment
  `AUTHORING`, sin credencial, con el curso sin IA (`AI_DISABLED`) o con bolsa agotada
  (`BUDGET_EXHAUSTED`), el trabajo falla de forma segura **sin** invocar al proveedor.
- El pedido HTTP sólo encola: un fallo de presupuesto o deployment se ve en el estado `FAILED`, no
  cambia el `202` de aceptación.
- En Prácticos, el gate de Cursos (`ai_enabled && authoring_enabled`) es fail-closed. Mientras Cursos
  no entregue el flag, no hay operación durable ni llamada a LLM. No se usa `llm_allowed` de Engine.
- El interruptor preexistente `llm.consumption.course-budget.enabled` viene **apagado** por default.
  Para que la bolsa de la cohorte se aplique de verdad en producción, la operación debe encenderlo;
  con el default, el Gateway no ejecuta la verificación de agotamiento de `course_ai_budget`.

## 6. TTL y polling

| Lado | Parámetro | Default | Efecto |
|---|---|---|---|
| Prácticos | `app.authoring.operation-ttl` | `PT10M` | Una operación local que no progresa vence y no se acepta. |
| Prácticos | `app.authoring.proposal-ttl` | `P7D` | Una propuesta `PENDING_REVIEW` vence y no se acepta. |
| Prácticos | `app.authoring.max-active-operations-per-teacher-challenge` | `1` | Tope de operaciones activas por docente y desafío. |
| Prácticos | `app.authoring.max-pending-proposals-per-teacher-challenge` | `1` | Tope de propuestas pendientes por docente y desafío. |
| LLM | — | — | El estado durable admite `EXPIRED`, pero en LLM está **dormido**: `authoring_requests` no tiene TTL ni columna de expiración y ninguna transición lo alcanza. La TTL efectiva la gobierna Prácticos. No se inventa una TTL ni una migración en este corte. |

**Retención — recomendación, todavía NO aplicada:** se recomienda una tarea de limpieza de
seguimiento que borre `snapshot`, `instruction` y el ChangeSet generado **7 días después** del estado
terminal del pedido. En este corte no hay borrado, job ni DDL: la retención de LLM sigue **sin
implementar y sin ejecutarse**. La tarea de seguimiento debe fijar la fecha de corte, el estado
terminal de referencia (`READY`/`FAILED`/`EXPIRED`) y el registro de auditoría del borrado.

El front hace polling cada 2 s sólo mientras el estado local sea `PENDING_DISPATCH`, `ACCEPTED` o
`GENERATING`; se detiene en un estado terminal, pausa cuando la pestaña no está visible y respeta
`Retry-After` ante `429`. No hay SSE ni streaming.

## 7. Límites de contenido

| Límite | Dueño | Default |
|---|---|---|
| `app.authoring.max-file-bytes` | Prácticos | `65536` bytes por `after_content`; es cota de validación, no tamaño garantizado de generación. |
| `app.authoring.repository-path-policy` | Prácticos | `ALL_REPOSITORY_EXCEPT_GIT`: todo el repo salvo `.git` y sus hijos. |
| `authoring.require-base-revision` | Prácticos | `true`: sin `versionCommitSha` no se crea la operación. |
| `instruction` | LLM | Máximo 4000 caracteres; no vacía. |
| `base_revision` | LLM | Máximo 200 caracteres (columna `VARCHAR(200)` de V178); no vacía. |
| `path` de operación | LLM | Máximo 1000 caracteres; relativo, normalizado y sin `.git`. |
| `snapshot` | LLM | Puede estar vacío. Máximo 100 archivos y 262144 bytes UTF-8 sumando el `content` de todos; sin paths repetidos y con `sha256` coincidente. Excederlo responde `400 validation_error`. |

LLM valida schema, contexto, rutas, operaciones y hashes. Prácticos vuelve a validar todos sus
límites antes de crear la propuesta y antes de aceptar.

## 8. Aceptación y Git

- `ACCEPT` en Prácticos **no** llama Git, **no** llama `WorkspaceService.syncTemplate` y **no**
  modifica archivos del repositorio. Sólo devuelve al front los contenidos aceptados para actualizar
  los buffers de Monaco, que quedan como cambios sin guardar.
- Antes de aceptar, Prácticos compara `base_revision` con el `versionCommitSha` persistido bajo lock.
  Si cambió, la propuesta queda `STALE` y no se acepta (`409 stale_authoring_proposal`).
- El front compara `before_sha256` con el buffer local; si el profesor editó ese archivo, no se
  incorpora automáticamente y se muestra un diff de sólo lectura.
- El único camino que ejecuta Git sigue siendo el botón preexistente de guardar cambios del editor
  (`POST /template/sync`).

## 9. Trazabilidad y datos

- `X-Request-Id` y `traceparent` se conservan en el pedido durable, los logs y la respuesta de error.
- El estado HTTP no expone snapshot, instrucción, prompts, credenciales ni la respuesta cruda del
  modelo.
- La auditoría conserva deployment/modelo/uso permitido, sin claves de API.
- La cohorte (`course_cohort_id`) es la clave de partición de presupuesto, concurrencia y
  trazabilidad.
