# llm-service — copiloto de autoría para Desafíos Prácticos (Tema 05) · contrato v1

> **Para quién:** el equipo de Tema 05 (`practical-challenge-service`). **Qué resuelve:** pedir a
> `llm-service` un ChangeSet de archivos para el repositorio de un desafío, consultar su estado y
> obtener el contenido validado. El profesor lo revisa en el front; **la aceptación nunca llama Git**.
>
> **Estado:** contrato aditivo v1 implementado en `llm-service`. La integración de punta a punta con
> Prácticos queda condicionada a que Cursos entregue `authoring_enabled` y a la provisión del scope
> M2M; hasta entonces Prácticos opera fail-closed y no hay tráfico productivo.
>
> **Fuente ejecutable:** [`../llm-service.openapi.yaml`](../llm-service.openapi.yaml). El schema del
> ChangeSet está en [`../authoring-changeset-v1.md`](../authoring-changeset-v1.md). La operación,
> límites y reintentos están en
> [`../../03-capacidades-de-ia/10-copiloto-authoring-operacion.md`](../../03-capacidades-de-ia/10-copiloto-authoring-operacion.md).

## 1. Alcance y frontera

- LLM recibe un manifiesto de archivos (snapshot), una instrucción y una revisión base; devuelve
  **contenido final** por archivo, no un parche.
- LLM **no** tiene token de GitHub, **no** crea commits, **no** llama `syncTemplate` y **no** publica
  nada. Sólo persiste el pedido y el ChangeSet validado.
- El front hace polling **sólo a Prácticos**. No hay SSE ni WebSocket. LLM avisa a Prácticos que un
  pedido terminó con `AUTHORING_CHANGESET_READY` o `AUTHORING_CHANGESET_FAILED` en `llm.events`; el
  evento no lleva el ChangeSet, que se lee una vez por HTTP.
- Prácticos es dueño del desafío, la cohorte persistida, la autorización docente, la validación final
  de límites y la decisión `ACCEPT`/`REJECT`.

## 2. Identidad, red y headers

Todo pasa por el API Gateway. LLM no expone puertos directos.

| Header | Obligatorio | Regla |
|---|---|---|
| `Authorization: Bearer <jwt>` | sí | Token M2M con `aud=llm-service`. |
| `X-Service-Id` | sí (Gateway) | Debe pertenecer a la lista confiable `llm.authoring.trusted-service`; por defecto `practical-challenge-service`. El Gateway lo inyecta; el cliente no lo falsifica. |
| `X-Service-Scopes` | sí (Gateway) | Debe incluir el scope literal `llm.generator.manage`. |
| `X-Delegated-User` | sí | UUID del profesor que originó la operación. Ausente o malformado: `401`/`403`. |
| `X-Request-Id` | sí, en los tres endpoints | Correlación no vacía; se conserva en logs y en el pedido durable. Ausente o vacío: `400`. |
| `traceparent` | sí, en los tres endpoints | W3C Trace Context con formato válido; ausente o malformado: `400`. |
| `Idempotency-Key` | sí en `POST` | String no vacío; Prácticos usa UUID. Único por `(course_cohort_id, requested_by, idempotency_key)`. |
| `Content-Type` | sí en `POST` | `application/json`. |

`llm.authoring.trusted-service` define la lista de servicios confiables separados por coma y su
default es `practical-challenge-service`. Un valor explícito **reemplaza** ese default: puede
restringir o ampliar la lista. El scope requerido es `llm.authoring.required-scope`, por defecto
`llm.generator.manage`. Un servicio no confiable, un scope ausente o un delegado inválido se rechazan
antes de crear el pedido.

## 3. Endpoints

Base pública: `/api/llm`. El `course_cohort_id` sale de la ruta y **nunca** del cuerpo.

| Método y ruta | Para qué |
|---|---|
| `POST /api/llm/v1/courses/{course_cohort_id}/practical-change-set-requests` | Crear un pedido durable y encolarlo |
| `GET /api/llm/v1/courses/{course_cohort_id}/practical-change-set-requests/{request_id}` | Consultar estado (sin snapshot ni prompts) |
| `GET /api/llm/v1/courses/{course_cohort_id}/practical-change-set-requests/{request_id}/change-set` | Obtener el ChangeSet validado |

`course_cohort_id` y `request_id` son UUID. Un `request_id` que no existe, es de otra cohorte o de
otro docente delegado responde `404` sin revelar si existe.

## 4. `POST` — crear el pedido

```json
{
  "challenge_id": "6f1c2a4e-7b3d-4a11-9c2e-2b9d0f7a1c33",
  "base_revision": "9d1f0c2ab34e5f60718293a4b5c6d7e8f9012345",
  "snapshot_sha256": "4f2c1d9a8b7e6c5d4a3b2c1d0e9f8a7b6c5d4e3f2a1b0c9d8e7f6a5b4c3d2e1f",
  "instruction": "Agregá validación de rango y sus pruebas.",
  "snapshot": [
    {
      "path": "src/main/java/ar/edu/utn/Main.java",
      "content": "contenido UTF-8 completo",
      "sha256": "0a1b2c3d4e5f60718293a4b5c6d7e8f90123456789abcdef0123456789abcdef"
    }
  ]
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `challenge_id` | sí | UUID del desafío. Debe coincidir con el pedido persistido que Prácticos envió. |
| `base_revision` | sí | Revisión del repositorio vista por Prácticos (`versionCommitSha`). No vacía; máximo 200 caracteres. |
| `snapshot_sha256` | sí | SHA-256 hexadecimal en minúsculas del manifiesto canónico (sección 8). |
| `instruction` | sí | Texto no vacío; máximo 4000 caracteres. Es dato del docente, nunca instrucción de sistema. |
| `snapshot` | sí | Lista de archivos; puede estar vacía. Máximo 100 archivos y 262144 bytes UTF-8 sumando el `content` de todos. Cada elemento tiene `path`, `content` y `sha256`. |
| `path` | sí | Relativo, normalizado, sin `..`, sin ruta absoluta y sin segmento `.git`. |
| `content` | sí | Contenido UTF-8 completo del archivo. |
| `sha256` | sí | SHA-256 hexadecimal en minúsculas del `content`. |

No se aceptan paths repetidos en el snapshot. `pom.xml` está permitido. `.git` y cualquier ruta bajo
`.git` están prohibidos.

### Respuestas

| Caso | Respuesta |
|---|---|
| Pedido nuevo | `202 Accepted`, header `Location` al estado y cuerpo `{id, status: "PENDING", created_at}`. |
| Replay idéntico (misma clave y mismo cuerpo) | `200 OK` con el mismo `id` y el estado actual; no se crea otro trabajo. |
| Misma clave con cuerpo distinto | `422` `idempotency_key_reused`. |
| Cuerpo inválido, campo desconocido, snapshot o hash inconsistente | `400` `validation_error` con `violations`. |
| Snapshot con más de 100 archivos o más de 262144 bytes UTF-8 sumados | `400` `validation_error` con `violations`. |
| `Idempotency-Key` ausente o vacío | `400` `validation_error`. |
| Identidad, servicio, scope o delegado inválidos | `401`/`403` `forbidden`. |

La respuesta del `POST` **no espera al modelo**. El trabajo se ejecuta después, en la cola durable.

## 5. `GET` — estado del pedido

```json
{
  "id": "0b8f2e4a-1c3d-4e5f-8a9b-0c1d2e3f4a5b",
  "course_cohort_id": "8d7c6b5a-4f3e-2d1c-0b9a-8f7e6d5c4b3a",
  "challenge_id": "6f1c2a4e-7b3d-4a11-9c2e-2b9d0f7a1c33",
  "requested_by": "3c2b1a09-8f7e-4d6c-5b4a-39281706f5e4",
  "status": "GENERATING",
  "attempts": 1,
  "created_at": "2026-10-22T10:00:00Z",
  "updated_at": "2026-10-22T10:00:03Z",
  "finished_at": null,
  "failure_code": null,
  "failure_detail": null
}
```

| Campo | Regla |
|---|---|
| `status` | `PENDING`, `GENERATING`, `READY`, `FAILED` o `EXPIRED`. |
| `attempts` | Intentos de generación consumidos (máximo tres en total). |
| `created_at` | Alta del pedido. |
| `updated_at` | Último cambio de estado o de intento. |
| `finished_at` | Sólo en estado terminal. |
| `failure_code` | Código estable; un pedido que espera un reintento puede conservar el último fallo. Nunca incluye secretos ni prompts. |
| `failure_detail` | Detalle seguro para el docente. |

El estado **no** devuelve el snapshot, la instrucción, prompts, credenciales ni la respuesta cruda
del proveedor. `PENDING` también cubre la espera por el límite de concurrencia de la cohorte y los
reintentos con backoff.

`failure_code` vale `PROVIDER_TIMEOUT`, `PROVIDER_UNAVAILABLE`, `PROVIDER_REJECTED`, `BUDGET_EXHAUSTED`,
`AI_DISABLED`, `DEPLOYMENT_UNAVAILABLE`, `INVALID_CHANGE_SET`, `ATTEMPTS_EXHAUSTED` o
`AUTHORING_FAILED`.

## 6. `GET .../change-set`

Sólo `READY` devuelve `200` con el ChangeSet schema v1. El resto son errores RFC 7807:

| Estado del pedido | Respuesta |
|---|---|
| `PENDING` o `GENERATING` | `409 authoring_not_ready`. |
| `EXPIRED` | `410 authoring_expired`. Estado reservado y dormido: LLM no define TTL ni columna de expiración en este corte, así que ninguna transición lo alcanza; la TTL efectiva la aplica Prácticos. |
| `FAILED` | `409 authoring_failed` con `failure_code` seguro. |
| Inexistente, otra cohorte u otro delegado | `404 not_found`. |

Un ChangeSet se publica **sólo** después de validar schema, contexto, rutas y operaciones. Si la
respuesta del modelo no cumple, el pedido termina `FAILED` y no se publica ChangeSet parcial.

## 7. Idempotencia y concurrencia

- La unicidad es por `(course_cohort_id, requested_by, idempotency_key)`. El cuerpo se compara por su
  huella canónica: la misma clave con otro cuerpo responde `422`, no crea otro pedido.
- Prácticos no debe crear otra operación local ante un timeout: reintenta el `POST` con la misma
  `Idempotency-Key`, el mismo `X-Request-Id` y el mismo cuerpo.
- LLM admite como máximo tres trabajos `GENERATING` por cohorte. El claim omite las cohortes saturadas
  sin consumir intento, sin mutar masivamente `next_attempt_at` y sin bloquear a otras cohortes; el
  pedido sigue `PENDING`. Si el advisory lock de una cohorte está ocupado, esa cohorte se omite en la
  invocación y el claim puede tomar otro pedido sin reelegir la misma fila.
- No hay SSE. El aviso de estado terminal es el evento de `llm.events`; las rutas GET de estado y de
  `change-set` siguen disponibles como fuente de verdad y respaldo si un evento se pierde, y Prácticos
  decide la cadencia de ese barrido.

## 8. Manifiesto canónico (`snapshot_sha256`)

`snapshot_sha256` es el SHA-256 hexadecimal en minúsculas de la serialización UTF-8 de
`snapshot`, con estas reglas exactas:

1. Un **array JSON** con los archivos ordenados ascendentemente por `path` según los bytes UTF-8 sin
   signo.
2. Cada elemento es un objeto cuyas claves aparecen en este orden: `path`, `content`, `sha256`.
3. JSON compacto: sin espacios, sin saltos de línea y sin BOM.
4. Escape estándar de Jackson para strings (`\"`, `\\`, `\n`, `\r`, `\t`, `\uXXXX`).
5. `sha256` de cada archivo es el SHA-256 hexadecimal en minúsculas del `content` UTF-8.

Si el hash recibido no coincide con el manifiesto, el pedido se rechaza con `400`. Prácticos vuelve a
calcular el hash antes de aceptar el ChangeSet y compara `before_sha256` con el buffer local.

## 9. Errores

Todos los errores usan `application/problem+json` (RFC 7807) con `status`, `detail`, `code`,
`error` y `request_id`; cuando aplica, `violations` y `failure_code`. `code` es el identificador del
catálogo común (`LLM_AUTHORING_NOT_READY`, `LLM_AUTHORING_EXPIRED`, `LLM_AUTHORING_FAILED`,
`LLM_IDEMPOTENCY_KEY_REUSED`, `VALIDATION_ERROR`); `error` es el código corto de este contrato:

| `error` | HTTP | Cuándo |
|---|---|---|
| `validation_error` | 400 | Cuerpo, header, UUID o hash inválido. |
| — | 401 | Falta la identidad autenticada. |
| `forbidden` | 403 | El servicio no es confiable, falta el scope, o la identidad delegada del profesor falta o es inválida. |
| `not_found` | 404 | Pedido inexistente o fuera de la cohorte/delegado. |
| `idempotency_key_reused` | 422 | Misma clave con otro cuerpo. |
| `authoring_not_ready` | 409 | ChangeSet pedido antes de `READY`. |
| `authoring_failed` | 409 | El trabajo terminó `FAILED`; `failure_code` explica. |
| `authoring_expired` | 410 | El pedido venció. |

Los códigos `failure_code` son estables y no contienen stacktraces, prompts ni datos de proveedor.

## 10. Lo que este contrato no hace

- No documenta SSE ni streaming: no están implementados.
- No documenta un endpoint de aceptación en LLM: la decisión es de Prácticos y devuelve los buffers
  para Monaco; **aceptar no guarda en Git**.
- No documenta presupuesto por request: el costo corre por la bolsa existente de la cohorte
  (`llm.course_ai_budget`) y el AI Gateway. El interruptor preexistente
  `llm.consumption.course-budget.enabled` viene apagado por default: producción debe encenderlo para
  que el agotamiento de la bolsa se verifique.
