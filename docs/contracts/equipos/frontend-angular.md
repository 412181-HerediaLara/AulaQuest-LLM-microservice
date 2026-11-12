# Front End — Angular — contratos

## Alineación de contratos de PR #174

La referencia HTTP vigente es OpenAPI **3.17.0**: un desafío puede tener su calibración propia (ver "Calibración propia de un desafío") o hereda la del curso. La 3.16.0 suma que "Usar en este curso" acepta `Idempotency-Key` y "Probar conexión" tiene un tope por minuto (429 `rate_limited`). La 3.15.0 trajo "Mis keys" y "Usar en este curso" (ver la sección de IA del curso). La 3.13.1 permite repetir la URL de un proveedor (ver el 409 `credential_duplicated`); la 3.13.2 prueba la key al dar de alta un proveedor y rechaza URLs internas (ver la tabla de errores de Proveedores LLM). Las operaciones que heredaban seguridad global ahora declaran `gatewayUser`, `gatewayService` o ambas alternativas según los guards verificados. Las rutas existentes de moderation y generation conservan `serviceJwt` fuera de este cambio. La versión incorpora la ejecución de borradores de calibración, diagnostics autenticados, telemetría del Gateway y operaciones de documento RAG (muestra, retiro, chunks, imágenes y diagramas). `GET /public/ping` no forma parte del contrato privado. Los nombres JSON HTTP siguen el schema (snake_case salvo campos que el contrato conserva explícitamente en camelCase). Las respuestas administrativas y de calibración que antes apuntaban a `ApiObject` o `ApiPage` ahora usan schemas específicos, de modo que el workbench genera clientes tipados. Los nombres wire que siguen fuera de este contrato pertenecen a otra frontera (mentions del agente, consola de moderación local) y quedan enumerados con su motivo en `ContractCoherenceTest`.

Las diferencias detectadas al cotejar el scanner con el contrato y el resultado de la validación están registradas en [`2026-10-13-pr174-h6-alineacion-contratos.md`](../../registro/2026-10-13-pr174-h6-alineacion-contratos.md).

> Este documento es la vista de integración para Front End. Los estados de UX y el contrato del
> componente tienen una única fuente normativa en [Operación e ingeniería §6–§7](../../06-operacion-calidad-y-pruebas/01-operacion-e-ingenieria.md#6-qué-ve-el-usuario-cuando-algo-falla);
> aquí se conserva únicamente la relación con las pantallas y sus consumidores.

## Relación

Front End construye las pantallas que exponen lo que nuestros endpoints y eventos devuelven. Todo
lo que falta de este lado está en [`pendientes.md`](../../07-planificacion-y-trabajo-equipo/11-equipos/frontend-angular/pendientes.md).

**Desde ADR-027 (2026-10-14), las pantallas de proveedores, credenciales y modelos LLM consumen a
llm-service directo, a través del Gateway**, con la sesión del usuario: `/api/llm/admin/**` y
`/api/llm/model-assignments/**` para ADMIN, y `/api/llm/courses/{courseId}/…` para el docente del
curso o ADMIN. Ya no pasan por `/api/backoffice/llm/**`. Regla de autorización:
[Gateway §5](../../02-arquitectura-y-plataforma/06-gateway-y-discovery/04-seguridad-y-pipeline-de-filtros.md#5-usuario-del-gateway-en-la-administración-de-ia-adr-027).
Endpoints y errores: [diseño 14 §8 y §11](../../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md).

## Estados que las pantallas tienen que poder mostrar

No es un endpoint nuevo — son los valores de enum que ya salen de los contratos de otros
equipos y que las pantallas (ver [`pendientes.md`](../../07-planificacion-y-trabajo-equipo/11-equipos/frontend-angular/pendientes.md)) tienen que renderizar sin
inventar un estado nuevo:

| Pantalla | Enum a mostrar | Fuente |
|---|---|---|
| 1 — Chat del tutor | `completed \| blocked \| unavailable` | [`tema-05-desafios-practicos.md`](tema-05-desafios-practicos.md) |
| 2 — Estado del evaluador | `queued \| running \| completed \| failed` (job) + `score_pendiente_diferido` | [`tema-03-motor-de-desafios.md`](tema-03-motor-de-desafios.md) |
| 5 — Panel de moderación | `severidad: alta \| media \| baja` + `degradacion: prefiltro_solamente \| diferido` | [`tema-11-chat.md`](tema-11-chat.md) |

El caso más flojo hoy es el 1: no hay copy ni pantalla acordada para `unavailable` — ver
[`tema-05-desafios-practicos/pendientes.md`](../../07-planificacion-y-trabajo-equipo/11-equipos/tema-05-desafios-practicos/pendientes.md).

## Estados de error y contrato visual

La tabla de mensajes visibles y los siete estados (`inactivo`, `enviando`, `pensando`, `respondido`,
`bloqueado`, `sin_servicio`, `cuota_agotada`) están definidos una sola vez en [Operación e
ingeniería §6–§7](../../06-operacion-calidad-y-pruebas/01-operacion-e-ingenieria.md#6-qué-ve-el-usuario-cuando-algo-falla).
El Front End debe implementar esos valores literalmente, incluyendo el indicador `pensando`, los
mensajes genéricos de rechazo y el contador de cuota; no debe crear una variante local.

## Proveedores y modelos LLM (ADR-027)

Contrato de las pantallas **Backoffice → IA → Proveedores LLM** y **Modelos LLM**, y de la futura
**IA del curso**. La fuente de verdad de los esquemas es
[`llm-service.openapi.yaml`](../llm-service.openapi.yaml). Acá se explica cómo lo consume el front,
pantalla por pantalla, tal como lo muestra la maqueta del front.

### Camino de la llamada

```
Angular ──JWT──▶ API Gateway ──X-User-Id / X-User-Roles──▶ llm-service
   /api/llm/admin/...        valida el token             /api/llm/admin/... (sin reescritura)
```

- **URL:** el front llama `${environment.apiUrl}/llm/...`, que es `/api/llm/...`, con
  `HttpGenericService`. Nunca usa `/api/backoffice/llm/...`: esa ruta va a `backoffice-service`, que
  no está desplegado.
- **Qué manda el front:** solo `Authorization: Bearer <jwt>`, que ya agrega el interceptor de sesión,
  y `Content-Type: application/json`.
  - No manda `X-User-*` ni `X-Principal-*`: el Gateway los reemplaza.
  - Tampoco hace falta `Idempotency-Key`, salvo en `PUT /api/llm/model-assignments/**`, que ya lo
    exigía.
- **Quién autoriza:** el Gateway valida el JWT y llm-service exige el rol `ADMIN`. Las rutas de
  curso (F5/F6) van a aceptar también al docente activo del curso.
- **Nombres de campos:** todo el JSON va en `snake_case`.
- **Secretos:** la API key se manda **una sola vez** (alta o rotación) en `secrets` y nunca vuelve.
  Las respuestas traen solo `mask`. El front no la guarda en ningún signal, store ni `localStorage`
  después de enviarla.

### Errores: quién los genera y qué mostrar

| HTTP | Quién | Cuándo | Qué muestra el front |
|---|---|---|---|
| 401 | Gateway | JWT ausente o vencido | El interceptor de sesión (re-login) |
| 403 | llm-service | El usuario no es ADMIN | La página de acceso denegado que ya existe |
| 404 | llm-service | El proveedor o el modelo no existe o ya se quitó | Refrescar la lista y avisar con un toast |
| 409 `credential_duplicated` | llm-service | Nombre repetido en el alcance | Error en el campo `display_name` (`field`): "Ya hay un proveedor con ese nombre." La URL se puede repetir: dos cuentas del mismo proveedor ("Groq A" y "Groq B") conviven desde la HU 10111 |
| 409 `credential_in_use` | llm-service | Quitar un proveedor o un modelo en uso | Modal con `usages` (por ejemplo `TUTOR · principal · llama-3.3-70b-versatile`) y el botón "Ir a Modelos LLM" |
| 409 `model_limit` | llm-service | El proveedor ya tiene 3 modelos | Opción deshabilitada con "(límite de 3 del proveedor)" |
| 422 | llm-service | El proveedor rechazó la key o la configuración (`provider_code`, por ejemplo `PROVIDER_HTTP_401` o `PROVIDER_AUTHENTICATION_FAILED`). Desde la 3.13.2 el alta también prueba la key, igual que la rotación | "La clave no es válida (422). No se guardó nada en el vault ni en la base." En una rotación: "El proveedor rechazó la clave nueva. La clave actual sigue activa." |
| 422 `INVALID_CONFIGURATION` | llm-service | La URL del proveedor apunta a una dirección interna, local o de metadatos de la nube (3.13.2) | Error en el campo URL: "La URL tiene que ser la dirección pública del proveedor." El alta global no repite el motivo en `detail`; se reconoce por `provider_code` |
| 503 `provider_unavailable` | llm-service | Al dar de alta, el proveedor no respondió la prueba de la key (3.13.2) | "El proveedor no responde (503). No se guardó nada." |
| 429 | Gateway | Límite de tasa | Reintentar después de `Retry-After` |
| 503 `secret_store_unavailable` | llm-service | El Vault no responde | "El vault no responde (503). No se guardó nada." y las acciones bloqueadas |
| 503 / 504 | Gateway | llm-service caído o lento | Aviso genérico de servicio no disponible |

Todos los errores son RFC 7807 (`ProviderProblem`) e incluyen `request_id`. El `detail` está
escrito para el usuario y se puede mostrar tal cual.

### Pantalla Proveedores LLM

| Acción | Llamada | Respuesta |
|---|---|---|
| Cargar la pantalla | `GET /api/llm/admin/provider-credentials` y `GET /api/llm/admin/secret-store/status` | `{items: ProviderCredentialCard[]}` y `{store, reachable}` |
| Paso 1 del alta: protocolos | `GET /api/llm/admin/providers` | Protocolos instalados y sus campos (`credential_fields`: `key`, `label`, `secret`, `required`, `hint`) |
| Probar conexión (antes de guardar) | `POST /api/llm/admin/provider-credentials/connection-test` | `{latency_ms, models: [{model_id, display_name, kind}]}` |
| Agregar proveedor | `POST /api/llm/admin/provider-credentials` | `ProviderCredentialCard` |
| Menú → Probar conexión | `POST /api/llm/admin/provider-credentials/{id}/connection-test` | Igual que la prueba antes de guardar |
| Menú → Editar | `PATCH /api/llm/admin/provider-credentials/{id}` `{display_name?, configuration?}` | `ProviderCredentialCard` |
| Menú → Probar y rotar | `PUT /api/llm/admin/provider-credentials/{id}/secret` `{secrets}` | `ProviderCredentialCard` con `mask` y `rotated_at` nuevos |
| Menú → Quitar | `DELETE /api/llm/admin/provider-credentials/{id}` | 200, o 409 `credential_in_use` |

`ProviderCredentialCard` (ejemplo de Groq, ya asignado al Tutor):

```json
{
  "id": "53023570-5910-40b2-876a-caa660f1f9f6",
  "provider_key": "openai-compatible",
  "display_name": "Groq",
  "configuration": {"baseUrl": "https://api.groq.com/openai/v1"},
  "mask": "gsk_••••a91F",
  "state": "ACTIVE",
  "created_at": "2026-08-11T12:00:00Z",
  "rotated_at": "2026-10-02T09:30:00Z",
  "models": [
    {"id": "0c7e…", "model_id": "llama-3.3-70b-versatile", "kind": "chat"},
    {"id": "9a1b…", "model_id": "meta-llama/llama-guard-4-12b", "kind": "chat"}
  ],
  "usage": [
    {"function": "MODERATOR", "role": "principal", "deployment_id": "9a1b…", "model_id": "meta-llama/llama-guard-4-12b"},
    {"function": "TUTOR", "role": "principal", "deployment_id": "0c7e…", "model_id": "llama-3.3-70b-versatile"}
  ]
}
```

- "Cargada el" es `created_at` y "Rotada el" es `rotated_at` (nulo si nunca se rotó).
- La línea "Usado por" es `usage`. El rol puede ser `principal`, `respaldo 1`, `respaldo 2` o
  `candidato` (evaluador a calibrar).

**Cuerpo del alta según el protocolo.** Los campos salen de `credential_fields` de cada protocolo, así
que el formulario no asume OpenAI:

| Protocolo | `configuration` | `secrets` | Notas |
|---|---|---|---|
| `openai-compatible` (Groq, OpenAI, OpenRouter, DeepSeek, Mistral, Otro) | `{"baseUrl": "https://api.groq.com/openai/v1"}` | `{"apiKey": "gsk_…"}` | Los presets son una constante del front. La URL tiene que ser HTTPS. Acepta además `sessionHeader` opcional en `configuration` (nombre del header de sesión; si está, cada pedido de chat lo lleva; si nace de una conversación del tutor —tutor del desafío o chat RAG— con un id estable por conversación, y en cualquier otro pedido con un UUID nuevo por pedido). Ejemplo OpenCode Go: `baseUrl` `https://opencode.ai/inference/go/openai/v1`, `sessionHeader` `x-opencode-session`. El descriptor de `GET /api/llm/admin/providers` lo expone en `credential_fields` como campo público no requerido. |
| `anthropic` | `{}` | `{"apiKey": "sk-ant-…"}` | URL fija |
| `gemini` | `{}` | `{"apiKey": "AIza…"}` | URL fija; tiene modelos de embeddings |
| `onnx-local` | — | — | Viene instalado y no necesita clave (`mask`: "No necesita clave") |

Con `baseUrl` en `api.openai.com`, `openai-compatible` queda solo para la moderación del chat: "Probar
conexión" ofrece únicamente `omni-moderation-latest`, y registrar un modelo de chat o de embeddings
responde 400 `validation_error` con `field: model_id`. Los modelos ya registrados siguen funcionando.

**Flujo "Agregar proveedor" de la maqueta:**
1. `connection-test`. Si da 422, se muestra el error y no se guarda nada.
2. `POST provider-credentials`.
3. Toast "Encontramos N modelos. Asignalos en Modelos LLM.", con los modelos que devolvió el paso 1.

### Pantalla Modelos LLM (por función)

| Acción | Llamada |
|---|---|
| Opciones de cada selector | Los `models` de cada tarjeta, más los que devuelva `connection-test` del proveedor. Agrupados por proveedor y filtrados por `kind`: Embeddings solo `embedding`. Con el proveedor lleno (3 modelos activos), `connection-test` devuelve solo los ya registrados. |
| Elegir un modelo que todavía no está registrado | `POST /api/llm/admin/provider-credentials/{id}/models` `{model_id, kind?}` → `{id, model_id, kind}`. Si ya existía con el mismo `kind`, devuelve el mismo `id`; si estaba registrado con otro `kind`, responde 400 y hay que quitarlo y volver a registrarlo. |
| Guardar Moderador, Evaluador o Embeddings | `PUT /api/llm/model-assignments/{function}` `{model_deployment_id}` + `Idempotency-Key` |
| Guardar Tutor o Agente de código (principal + hasta 2 respaldos) | `PUT /api/llm/model-assignments/{tutor\|code_agent}/candidates` `{principal_model_deployment_id, backups: [{model_deployment_id, priority}]}` + `Idempotency-Key`. Los modelos tienen que ser de proveedores configurados distintos (Groq y OpenRouter cuentan como distintos). |
| Evaluador: candidato y calibración | Las rutas `/api/llm/admin/evaluator-models/**` que ya existen |
| Quitar un modelo que ya no se usa | `DELETE /api/llm/admin/model-deployments/{id}` (204, o 409 si una función lo usa) |

**OpenAPI 4.16.0 — función sin modelo asignado (2026-10-23).** `GET
/api/llm/model-assignments/{function}` responde **200** con `{"model_deployment_id": null}` cuando
la función todavía no tiene asignación; ya no responde `503`. La pantalla debe mostrar "sin modelo
asignado" en esa tarjeta y **no reintentar** la llamada (el `forkJoin` tiene que resolver con
`catchError` por rama). El `503` queda solo para una caída real de storage (`dependency: storage`).
En las rutas internas, la misma condición se informa como `503` con `error: model_not_assigned` y
`code: LLM_MODEL_NOT_ASSIGNED`, distinguible del `503` de storage.
`GET /api/llm/model-assignments/{function}/candidates` responde **404** con `error:
model_not_assigned` cuando no hay asignación (antes `503`). Vale también para `code_agent`: sin modelo, el agente de código está deshabilitado (no hereda del Tutor) y la tarjeta debe mostrarlo.

### IA del curso (Curso → Configuración → IA del curso)

Lo usa el **docente activo del curso** o un ADMIN; llm-service lo verifica con courses-service.
Cualquier docente activo (incluido el de solo lectura) ve la configuración; para cambiarla
(keys, pruebas de conexión, modelos y asignaciones) hace falta permiso de escritura en el curso.
Sin ese permiso, llm-service responde 403 "El actor no tiene permisos de escritura en este curso".
`{courseId}` es el `cohortId` de la ruta del front. Las formas son las mismas que las globales.

**Claves del curso:** solo se ven y se usan en ese curso. Van al Vault en la ruta del curso.

| Acción | Llamada |
|---|---|
| Listar | `GET /api/llm/courses/{courseId}/provider-credentials` → `{items: ProviderCredentialCard[]}` |
| Línea del Vault y paso 1 del alta | `GET /api/llm/courses/{courseId}/secret-store/status` y `GET /api/llm/courses/{courseId}/providers`: las mismas respuestas que las globales, para el docente |
| Probar antes de guardar | `POST /api/llm/courses/{courseId}/provider-credentials/connection-test` |
| Agregar | `POST /api/llm/courses/{courseId}/provider-credentials` |
| Editar / Probar y rotar / Quitar | `PATCH …/{id}`, `PUT …/{id}/secret`, `DELETE …/{id}` (409 si una función del curso la usa) |
| Probar guardada / registrar modelo | `POST …/{id}/connection-test`, `POST …/{id}/models` |
| Quitar un modelo de una clave del curso | `DELETE /api/llm/courses/{courseId}/model-deployments/{id}` |

Una clave de otro curso o una global responde 404 en estas rutas.

**Modelos del curso**, por función:

| Acción | Llamada |
|---|---|
| Modelos elegibles | `GET /api/llm/courses/{courseId}/model-deployments`: todos los globales habilitados más los de las claves del curso |
| Qué rige hoy | `GET /api/llm/courses/{courseId}/model-assignments` → todas las funciones del curso con `source` (`COURSE` o `GLOBAL`), `activation_state` e `inherited_from` (`TUTOR` cuando el agente hereda) |
| Personalizar | `PUT /api/llm/courses/{courseId}/model-assignments/{tutor\|moderator\|evaluator\|embedding\|practical_grader\|authoring\|open_answer_grader\|generator\|agent\|code_agent}` `{principal_model_deployment_id, backups?}`. Una regla incumplida responde 422 con el motivo en `detail` (modelo de otro curso, tipo equivocado, proveedor repetido, modelo no habilitado o proveedor no instalado). Lo elegido se usa tal cual: si falla, no cae a lo global |
| Volver a la global | `DELETE /api/llm/courses/{courseId}/model-assignments/{function}` |
| Indicador en Modelos LLM (ADMIN) | `GET /api/llm/admin/course-model-overrides` |

```json
{
  "function": "TUTOR",
  "source": "COURSE",
  "principal_model_deployment_id": "0c7e…",
  "backups": [{"model_deployment_id": "9a1b…", "priority": 1}],
  "activation_state": "ACTIVE"
}
```

**Reglas que valida el back** (400, con el motivo en `detail` para mostrarlo tal cual):
- solo el Tutor admite respaldos, hasta 2, y de proveedores configurados distintos;
- solo modelos globales habilitados o de claves del mismo curso;
- Embeddings acepta solo modelos `kind: embedding`, y el resto solo `chat`.

**Evaluador del curso:** queda `PENDING_CALIBRATION` hasta que se active una calibración del curso
que lo haya calibrado, y mientras tanto sigue rigiendo el anterior. Mostrar "Pendiente de
calibración del curso". Para pasar a `ACTIVE` el modelo necesita además la calibración base de la
plataforma; las corridas de `/courses/{id}/calibrations` ya calibran el evaluador del curso.

**Consumo:** la decisión es que todo lo que use el curso cuente contra su presupuesto de IA, con su
clave o con la de la plataforma, y que las claves propias no descuenten los fondos globales. Eso es
la fase F7 del plan y todavía no está implementado.

### "Mis keys" y "Usar en este curso" (OpenAPI 3.15.0, 2026-10-16)

Cada docente tiene sus propias keys y las usa en cualquier curso donde sea docente activo. Maneja
solo las suyas: no ve ni puede asignar las de otro docente, aunque compartan el curso.

| Acción | Llamada |
|---|---|
| Listar mis keys (con modelos y en qué cursos se usan) | `GET /api/llm/me/provider-credentials` → `{items: ProviderCredentialCard[]}` |
| Paso 1 del alta y línea del Vault | `GET /api/llm/me/providers`, `GET /api/llm/me/secret-store/status` |
| Alta, probar, editar, rotar y quitar | `POST /api/llm/me/provider-credentials`, `POST …/connection-test`, `PATCH …/{id}`, `PUT …/{id}/secret`, `DELETE …/{id}` |
| Modelos de una key mía | `POST /api/llm/me/provider-credentials/{id}/models`, `DELETE /api/llm/me/model-deployments/{id}` |
| Usar en este curso (un paso, todo o nada) | `POST /api/llm/courses/{courseId}/ai-setup` `{credential_id \| new_credential, model_id, kind?, functions: [tutor, moderator, evaluator, embedding]}` → `{credential_id, model, functions: CourseModelAssignment[]}` |
| Modelos que se pueden elegir en el curso | `GET /api/llm/courses/{courseId}/model-deployments`: cada item trae `kind` (para que Embeddings ofrezca solo `embedding`), `credential_id`, `credential_name`, `credential_scope` (`GLOBAL`, `COURSE` o `USER`) y `mine` |
| Quién asignó cada función | `assigned_by_user_id` y `assigned_at` en `CourseModelAssignment`; gana la última asignación |

- Solo usuarios con rol de docente (`PROFESSOR`, `GESTOR`, `TEACHER`, `DOCENTE`) usan `/me/**`; el
  admin recibe 403 y sigue con las keys globales.
- Asignar la key de otro docente responde 422 "El modelo usa la key de otro docente".
- `ai-setup` con `credential_id` y `new_credential` a la vez, o sin ninguno, responde 422.
- `ai-setup` acepta `Idempotency-Key` (3.16.0, opcional): mandá una por intento del usuario y repetila en los reintentos. Con la misma clave y el mismo pedido vuelve la primera respuesta, sin cargar otra key; con otro pedido responde 422.
- "Probar conexión" (`.../connection-test`) responde 429 `rate_limited` con `Retry-After` si el usuario probó más de 10 veces en el último minuto (3.16.0): mostrá cuántos segundos esperar.
- Con el Vault caído, invocar responde 503 `secret_store_unavailable`, igual que en el alta.

## Nota aparte, no es contrato

`15-sincronizacion-arquitectura-y-despliegue.md` sincroniza con la unidad curricular de Front
End (Programación IV) — nginx como gateway, rolling update, etc. **No define contratos ni
requisitos nuestros**, es contenido pedagógico compartido que además nutre el glosario de
infraestructura (`11-glosario-y-metadata.md`).

### Calibración propia de un desafío (OpenAPI 3.17.0, 2026-10-17)

Es opcional: un desafío sin calibración propia **hereda la activa del curso**.

| Acción | Llamada |
|---|---|
| Ver si la que rige es propia o heredada | `GET /api/llm/courses/{courseId}/challenge-calibrations/{challengeId}/governing` → `{source: CHALLENGE \| COURSE \| NONE, calibration_run_id}` |
| Crear el borrador del desafío (hereda del curso) | `POST /api/llm/courses/{courseId}/challenge-calibrations` `{challenge_id, baseline_run_id}` |
| Cambiar el Golden Set del desafío | `PUT .../challenge-calibrations/{challengeId}/draft` `{golden_set_version_id}` (un Golden Set publicado del curso) |
| Calibrar el desafío | `POST .../challenge-calibrations/{challengeId}/runs` con `Idempotency-Key` → 202 con la corrida |
| Hacer que rija la calibración aprobada | `POST .../challenge-calibrations/{challengeId}/activation` `{run_id}` |
| Volver a heredar la del curso | `DELETE .../challenge-calibrations/{challengeId}/activation` |

Errores a contemplar:

- **409:** el curso no tiene una calibración activa y aprobada; el borrador parte de una calibración
  vieja del curso (hacer rebase); el desafío ya tiene intentos calificados (conserva la calibración
  con la que empezaron).
- **422:** el borrador cambia skills o pesos; por ahora solo se puede reemplazar el Golden Set.

### Códigos estables de calibración (OpenAPI 3.21.0)

Los errores que la UI tiene que distinguir traen `code`, además del `detail` en castellano que ya
venía. La pantalla decide por `code`, nunca por el texto.

| Status | `code` | Cuándo | Qué mostrar |
|---|---|---|---|
| 409 | `CALIBRATION_VERSIONS_NOT_PUBLISHED` | La rúbrica o el Golden Set no son versiones publicadas del curso | Volver a elegir versiones publicadas |
| 409 | `CALIBRATION_MODEL_NOT_SELECTED` | No hay modelo candidato (ni del curso ni global) | Explicar que falta elegir el modelo del Evaluador |
| 409 | `CALIBRATION_PREVIEW_INVALID` | El token de la vista previa venció, ya se usó o los desafíos no coinciden | Pedir una vista previa nueva y reconfirmar |
| 409 | `CALIBRATION_RUN_NOT_PASSED` | Se intenta activar una corrida que no aprobó (o su grupo no es estable) | No ofrecer activar; esperar o calibrar de nuevo |
| 409 | `CALIBRATION_RECALIBRATION_REQUIRED` | Cambiaron las skills del curso desde la corrida | Iniciar una calibración nueva |
| 409 | `CALIBRATION_ACTIVATION_CONFLICT` | Otra activación llegó primero | Recargar el estado |
| 409 | `CALIBRATION_PRECONDITION_REQUIRED` | El curso no tiene calibración activa (desafío) | Estado vacío con "Ir a la calibración del curso" |
| 409 | `CALIBRATION_CHALLENGE_DRAFT_REQUIRED` | Se corre un desafío sin borrador | Crear el borrador primero |
| 409 | `CALIBRATION_REBASE_REQUIRED` | El borrador parte de una calibración vieja del curso | Ofrecer el rebase |
| 409 | `CALIBRATION_CHALLENGE_LOCKED` | El desafío ya tiene intentos calificados | Explicar que conserva la calibración con la que empezaron |
| 422 | `CALIBRATION_OVERLAY_CHANGE_UNSUPPORTED` | El borrador cambia skills o pesos | Solo se puede reemplazar el Golden Set |
| 409 | `CALIBRATION_CANCELLATION_UNSUPPORTED` | Cancelar una corrida | No hay botón de cancelar |
