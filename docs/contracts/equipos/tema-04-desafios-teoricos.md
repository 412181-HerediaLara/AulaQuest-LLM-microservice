# Contrato Tema 04 ↔ Tema 07: generador de preguntas teóricas

> **Estado:** **acordado** entre Tema 04 y Tema 07 (cierre del 2026-10-10), salvo el ajuste del `403` del
> 2026-10-11 (rol `PROFESSOR` y control de cohorte configurable), que está **propuesto** hasta el acuse de
> Tema 04. Reemplaza la nota anterior de Tema 04, que decía que no había integración con `llm-service`.
> **Redactó:** Tema 04 (Grupo 04). Tema 07 lo publica acá y lo mantiene alineado con el código y con
> [`llm-service.openapi.yaml`](../llm-service.openapi.yaml), que es la fuente de verdad del cable.
> **Base:** código de `2026-P4-BE/tpi-llm` en `4aa9a448`
> (`GenerationRequestController`, `GenerationDraftController`, `ApiExceptionHandler`).
> **Lo nuevo de Tema 07** (opción A, rol `PROFESSOR`, consulta a cursos y listado de material, E10)
> ya está en `develop`: llegó con la rama `feature/generador-acceso-docente-y-material` (PR #128).
> Desde el 2026-10-15 el estado del pedido también devuelve `parameters` (sección 5.2).
> Las secciones marcadas con 🟡 dependen de algo que sigue abierto.

---

## 1. Alcance

| Parte | Responsable |
|---|---|
| Generar preguntas, guardar el borrador, revisarlo, regenerar y aprobar | Tema 07 (`llm-service`), con sus endpoints actuales |
| Toda la interfaz del profesor (formulario, seguimiento, revisión, importación) | Tema 04, en el front compartido (`features/challenges/theoretical-challenges`) |
| Pasar las preguntas aprobadas al banco de ítems | Tema 04, con `POST /api/theoretical-challenge/items` más el campo `origin` para no duplicar (sección 9.1) |
| Corregir las respuestas de los alumnos | Tema 04, con su código actual (sin IA) |

- Es una función **opcional** para el profesor: le ahorra pensar preguntas y respuestas. Las preguntas
  importadas se usan igual que las cargadas a mano.
- Tema 04 **no usa componentes ni código de front de Tema 07** (`labs/angular/generador-interfaz`). Solo consume
  endpoints HTTP.
- **Fuera de este contrato:**
  - la corrección de respuestas abiertas, que tiene su propio contrato:
    [`tema-04-corrector-preguntas-abiertas-propuesta.md`](tema-04-corrector-preguntas-abiertas-propuesta.md)
    (P-01 quedó superada el 2026-10-15);
  - la entrega de servicio a servicio del conjunto aprobado (historia ref 4620), que con este diseño
    Tema 04 no necesita;
  - tipos de pregunta que no sean los del generador (hoy siete, ver `04-esquema-preguntas-teoricas.md`).

---

## 2. Flujo desde la vista del profesor

1. **Elegir el material.** El profesor elige de uno a cinco documentos del curso y, opcionalmente, un
   rango de páginas de cada uno. La lista sale de E10 (sección 5.6).
2. **Armar el pedido.** Elige:
   - cuántas preguntas quiere (1 a 30);
   - el reparto por tipo y por dificultad, en porcentajes que suman 100;
   - opcionalmente, un tema de foco y unas indicaciones.
3. **Esperar.** El front consulta el estado hasta que el pedido queda `READY` o `FAILED`. El profesor
   puede salir de la pantalla y volver: sus pedidos se listan.
4. **Revisar el borrador.** Por cada pregunta ve el enunciado, la respuesta, la dificultad y el
   fragmento del material del que salió. Puede:
   - editarla;
   - aprobarla o descartarla;
   - pedir que se regenere (hasta 3 veces).
5. **Aprobar el conjunto.** Una vez aprobado, el conjunto no se puede modificar. Para cambiarlo hay que
   abrir una versión nueva.
6. **Importar al banco.** El front toma las preguntas `APPROVED` del borrador `APPROVED`, las convierte
   a ítems de Tema 04 (sección 9) y las da de alta en el banco del profesor.

---

## 3. Autorización

**Antes (en `develop`):** los nueve endpoints exigían una llamada de servicio (`X-Service-Id:
admin-service` con el scope `llm.generator.manage` y el docente en `X-Delegated-User`). El profesor
desde el navegador recibía **401**.

**Opción A, acordada con Tema 07 (cierre del 2026-10-10):** `llm-service` acepta al profesor como
usuario autenticado por el API Gateway, en los nueve endpoints y en E10. Los pedidos y los borradores
son de Tema 07, y la validación queda donde está el dato.

- **Ruta:** `llm-service` está en el `GATEWAY_ALLOWLIST` y el Gateway enruta todo `/api/llm/**`. Que
  deje pasar a usuarios con rol docente lo confirma Tema 01; lo gestiona Tema 07.
- **Sesión:** viaja en la cookie `fu_at`. El Gateway la valida, borra los headers de identidad que mande
  el navegador e inyecta `X-Principal-Type: user`, `X-User-Id` y `X-User-Roles`. Para el profesor, el
  rol de plataforma es **`PROFESSOR`**.
- **Rol:** el generador acepta **solo `PROFESSOR`**, y lo decide el rol que el Gateway inyecta en
  `X-User-Roles`:
  - pasa un usuario con rol `PROFESSOR`;
  - `PROFESSOR_READ_ONLY`, `GESTOR`, `TEACHER`, `DOCENTE` y alumno reciben **403**.
- **Cohorte:** por defecto `llm-service` también exige que el docente lo sea de la cohorte
  (`llm.generator.require-membership=true`), consultando
  `GET /api/course/course-cohorts/{id}/membership?user_id=` con su token de servicio. Un docente ajeno a
  la cohorte, un curso ajeno y uno inexistente reciben el mismo `403`.
- **Excepción transitoria (decisión de producto, 2026-10-11):** mientras el token de servicio contra
  cursos no sea válido, el server puede correr con `require-membership=false`. En ese modo cualquier
  `PROFESSOR` opera sobre cualquier `courseCohortId` y ve el material de esa cohorte, y courses no se
  consulta. Se vuelve a `true` cuando Identity dé el alta del cliente (historia 8091). Pasar de un modo a
  otro cambia quién recibe `403`, así que se avisa a Tema 04. Mientras dure la excepción el generador corre con
  el productor simulado o el `demo` (material de prueba y modelo falso, sin gasto de modelo): con el productor
  real y `require-membership=false`, `llm-service` no arranca (cambio operativo de Tema 07, no del contrato
  HTTP). Detalle del modo prueba en `docs/03-capacidades-de-ia/05-pedido-de-generacion.md`.
- **Respuestas:**

  | Situación | Respuesta |
  |---|---|
  | Sin identidad | `401` |
  | Con sesión, sin rol `PROFESSOR` (alumno, gestor, solo lectura) | `403` |
  | Rol `PROFESSOR`, pero no docente activo de esa cohorte | `403` (con el control de membresía activo) |
  | Cursos no disponible o mal configurado | `503` (con el control de membresía activo) |

- **Sin cambios:** el camino de servicio (`admin-service` + `llm.generator.manage`) sigue funcionando
  para la demo y el Backoffice. El profesor no necesita ese scope.

> 🟡 **Pendiente de Tema 07, con aviso a Tema 04:** pedir el token de servicio por `client_credentials`
> y conseguir su alta con Identidad. Hasta entonces no se puede probar contra courses-service real: la
> integración se prueba con sus mocks y el fixture de la respuesta de cursos
> (`respuesta-g04-a-llm-generador-ronda-2.md`).

**Alternativa descartada (opción B).** Se conserva por si la decisión cambia.

> ⚠️ **NO ELEGIR LA OPCIÓN B COMO RECOMENDABLE SIN ANTES ALERTAR SUS RIESGOS DE DOMINIO.**
> Quien la proponga o la acepte tiene que revisar antes con Tema 07 estos riesgos:
>
> 1. **Teóricos pasa a intermediar un dominio que no es suyo.** Los pedidos, los borradores y su
>    revisión son de Tema 07. Teóricos quedaría reenviando nueve endpoints ajenos, en contra de la regla
>    de la frontera (`CONTRIBUTING.md` §7: lo de otro grupo se consulta, no se modela).
> 2. **Dos validaciones que pueden no coincidir.** Teóricos chequearía el rol en la cohorte y Tema 07
>    volvería a chequearlo con su propio criterio. Un caso como `PROFESSOR_READ_ONLY` podría pasar de un
>    lado y no del otro, y el profesor recibiría respuestas contradictorias.
> 3. **Un privilegio alto en manos de Teóricos.** Con `llm.generator.manage` y `X-Delegated-User`,
>    nuestro servicio podría actuar en nombre de cualquier docente. Un error nuestro permitiría pedir,
>    editar o aprobar borradores como otra persona, y la auditoría de Tema 07 registraría a ese docente
>    como autor.
> 4. **Datos sensibles pasando por nuestro back.** Las respuestas correctas y los fragmentos del material
>    atravesarían Teóricos, que tendría que garantizar que nunca terminen en logs.
> 5. **Acoplamiento y disponibilidad.** Cada cambio del contrato de Tema 07 obliga a cambiar nuestros
>    endpoints espejo, y si Teóricos se cae, el generador deja de funcionar para los profesores.
> 6. **El tiempo se suma.** La llamada haría dos pasos por el Gateway (navegador → Teóricos → Tema 07),
>    cada uno con su corte de 25 s, y la regeneración ya puede superar ese tiempo con un solo paso.
>
- El back de Tema 04 queda como servicio de confianza y reenvía las llamadas del profesor con
  `X-Delegated-User`.
- Reutiliza lo de la HU23 (PR #64 del back): `G02Port.membershipOf` para confirmar el rol `PROFESSOR`
  en la cohorte y `ServiceTokenClient` para el token de servicio.
- Tema 07 tiene que:
  - publicar `llm.generator.manage` en sus `offers`;
  - aceptar `theoretical-challenge-service` como servicio de confianza.
- Tema 04 tiene que:
  - sumar `llm.generator.manage` a sus `needs`;
  - exponer un endpoint propio por cada uno de los nueve de Tema 07.
- No es la preferida por ese costo y porque el chequeo de docente quedaría duplicado.

---

## 4. Convenciones

- **Base:** `/api/llm/v1/courses/{course_cohort_id}/generation-requests`, siempre por el API Gateway.
  E10 cuelga de `/api/llm/v1/courses/{course_cohort_id}/generation-material`.
- **JSON en `snake_case`.** Los valores de enum van en mayúscula (`MULTIPLE_CHOICE`, `EASY`, `READY`).
  Los campos sin valor **no se envían** (`non_null`), así que un campo ausente equivale a `null`.
- **Trazabilidad:** el front envía `X-Request-Id` y `traceparent`. Los errores devuelven `request_id`.
- **`Idempotency-Key`:** UUID obligatorio en el `POST` del pedido.
  - El front lo genera **una vez por envío del formulario** y lo reutiliza si reintenta ese mismo envío
    (por un corte de red, por ejemplo).
  - Si el profesor cambia el formulario, se genera una clave nueva.
- **Errores:** `application/problem+json` con `status`, `title`, `detail`, `instance`, `request_id` y,
  en casi todos los casos, `error`.
  - El front decide por **`status` + `error`**, nunca por `detail` ni `title`, que son texto para
    personas y pueden cambiar.
  - El 401 no trae `error`: se decide solo por el status.
- **Campos y tipos desconocidos:** el front ignora los campos que no conoce. Una pregunta con un `type`
  que no conoce se muestra como "tipo no soportado" y no se importa, pero no rompe el resto del
  borrador.

---

## 5. Endpoints que consume Tema 04

Las rutas son relativas a la base de la sección 4.

| # | Método y ruta | Para qué | Éxito |
|---|---|---|---|
| E1 | `POST /` | Pedir una generación | `202` + `Location` (nuevo) o `200` (repetido) |
| E2 | `GET /` | Listar los pedidos del docente que consulta en el curso-cohorte | `200` |
| E3 | `GET /{generation_request_id}` | Consultar el estado de un pedido | `200` |
| E4 | `GET /{generation_request_id}/draft[?version=N]` | Leer el borrador (última versión o la `N`) | `200` |
| E5 | `PATCH /{generation_request_id}/draft/questions/{question_id}` | Editar una pregunta | `200` |
| E6 | `PUT /{generation_request_id}/draft/questions/{question_id}/review` | Aprobar, descartar o volver a pendiente | `200` |
| E7 | `POST /{generation_request_id}/draft/questions/{question_id}/regeneration` | Regenerar una pregunta (sincrónico) | `200` |
| E8 | `POST /{generation_request_id}/draft/approval` | Aprobar el conjunto | `200` |
| E9 | `POST /{generation_request_id}/draft/versions` | Abrir una versión nueva a partir de una aprobada | `201` + `Location` |
| E10 | `GET /api/llm/v1/courses/{course_cohort_id}/generation-material/documents` | Listar el material que el profesor puede elegir | `200` |

E10 es nuevo (respuesta de Tema 07 a la duda 4). Ya está en `develop` (PR #128).

### 5.1 E1: pedir una generación

Headers: `Idempotency-Key: <uuid>`, `Content-Type: application/json`.

```json
{
  "kind": "THEORY",
  "total_questions": 10,
  "type_percent": { "multiple_choice": 50, "true_false": 20, "short_answer": 10, "open_answer": 20 },
  "difficulty_percent": { "easy": 30, "medium": 50, "hard": 20 },
  "documents": [
    { "document_id": "…", "page_from": 1, "page_to": 12 },
    { "document_id": "…" }
  ],
  "focus_topic": "normalización",
  "instructions": "Preguntas cortas, sin código."
}
```

| Campo | Obligatorio | Regla (topes por defecto de `llm.generator.*`) |
|---|---|---|
| `kind` | sí | Tema 04 siempre manda `THEORY` |
| `total_questions` | sí | 1 a 30 |
| `type_percent` | sí | enteros por tipo, suman 100. Las claves van en snake_case; también se aceptan en mayúscula. La misma clave en las dos formas da 400 |
| `distribution` | no | cantidades exactas: `[{ type, easy, medium, hard, choices? }]`, un tipo por fila, cada cantidad hasta el tope de preguntas, que suman `total_questions`. En `MULTIPLE_CHOICE`, `choices` lleva una forma `{ options, correct }` por pregunta (de 2 a 6 opciones, con alguna incorrecta); una pregunta con varias correctas usa `correct_option_indexes` en lugar de `correct_option_index`. Con este campo no hacen falta los porcentajes y, si llegan, se ignoran. |
| `difficulty_percent` | sí | enteros por dificultad, suman 100. Mismas reglas de claves que `type_percent` |
| `documents` | sí | 1 a 5, sin repetir; `page_from` y `page_to` son opcionales y tienen que existir en el documento |
| `focus_topic` | no | hasta 200 caracteres |
| `instructions` | no | hasta 1000 caracteres |

El front valida los topes y las sumas antes de enviar, para no gastar el pedido en un 400. La
validación final es la del servicio:

- `focus_topic` e `instructions` se rechazan si parecen un intento de inyección.
- Ninguno de los dos cambia la cantidad, los tipos ni la dificultad.

### 5.2 E1, E2 y E3: estado del pedido

```json
{
  "id": "…",
  "kind": "THEORY",
  "status": "FAILED",
  "total_questions": 10,
  "created_at": "2026-10-10T10:00:00Z",
  "started_at": "2026-10-10T10:00:02Z",
  "finished_at": "2026-10-10T10:01:30Z",
  "attempts": 3,
  "failure_code": "INSUFFICIENT_MATERIAL",
  "failure_detail": "…",
  "parameters": {
    "type_percent": { "multiple_choice": 50, "true_false": 20, "short_answer": 10, "open_answer": 20 },
    "difficulty_percent": { "easy": 30, "medium": 50, "hard": 20 },
    "documents": [
      { "document_id": "…", "page_from": 1, "page_to": 12 },
      { "document_id": "…" }
    ],
    "focus_topic": "normalización",
    "instructions": "Preguntas cortas, sin código."
  }
}
```

- **`parameters` (nuevo, aditivo, 2026-10-15):** objeto opcional con lo que se pidió, para reintentar
  cualquier pedido, fallido o no, con los mismos parámetros. Viene en E1, E2 y E3.
  - Tiene el mismo formato que acepta E1 (sección 5.1), sin `kind` ni `total_questions`, que ya están
    en el estado. Para reintentar, el front arma el cuerpo con `kind`, `total_questions` y los campos
    de `parameters`, y lo manda con un `Idempotency-Key` nuevo. Pasa por la misma validación que
    cualquier pedido y crea un pedido nuevo.
  - Las claves de `type_percent` y `difficulty_percent` van en snake_case y minúscula. Lo opcional
    que no se pidió (`page_from`, `page_to`, `focus_topic`, `instructions`) no se envía.
  - Solo lo ve el docente que hizo el pedido. Otro docente de la cohorte recibe `404` en E3 y no lo
    ve en E2, así que sus `instructions` no llegan a nadie más. El front tampoco debe registrarlas.

- E2 devuelve `{ "items": [ <estado>, … ] }`, del más nuevo al más viejo. Trae solo los pedidos del
  docente que consulta, con un tope de 100 y sin paginar. Cada pedido con borrador suma `draft`: su
  última `version`, su `status` y sus `counts` (`pending`, `approved`, `discarded`).
- **`status`:**

  | Valor | Qué hace el front |
  |---|---|
  | `PENDING` o `GENERATING` | sigue consultando |
  | `READY` | habilita la revisión |
  | `FAILED` | muestra el motivo |

- **Consulta del estado:** E3 cada 3 s mientras el pedido esté `PENDING` o `GENERATING`. Después de un
  minuto, cada 10 s. Se corta al salir de la pantalla.
- **`failure_code`:** `GENERATION_FAILED`, `INSUFFICIENT_MATERIAL`, `INVALID_REQUEST` o
  `ATTEMPTS_EXHAUSTED`. El front decide por el código; `failure_detail` es solo informativo.
- Un pedido que vuelve a `PENDING` para reintentarse puede traer el `failure_code` del intento
  anterior. El front no lo trata como fallo mientras el estado no sea `FAILED`.
- **El material se gasta.** Un fragmento que respaldó una pregunta aprobada de un conjunto aprobado no
  se vuelve a usar. Pedidos sucesivos sobre el mismo documento pueden traer menos preguntas o terminar en
  `INSUFFICIENT_MATERIAL`. Ante ese código, el front explica que el material elegido no alcanzó o ya se
  usó en preguntas aprobadas, y sugiere sumar documentos o páginas. Un borrador descartado no gasta
  material.

### 5.3 E4, E8 y E9: borrador

```json
{
  "generation_request_id": "…",
  "version": 1,
  "status": "IN_REVIEW",
  "counts": { "pending": 8, "approved": 1, "discarded": 1 },
  "created_at": "2026-10-10T10:01:30Z",
  "approved_by": "…",
  "approved_at": "…",
  "questions": [ <pregunta>, … ]
}
```

- `status` es `IN_REVIEW` o `APPROVED`.
- `approved_by` y `approved_at` vienen solo si `status` es `APPROVED`.
- E8 acepta el cuerpo opcional `{ "acknowledge_retired_sources": true }`.
- E9 responde con la versión nueva, en `IN_REVIEW`. Las preguntas conservan su estado de revisión y las
  regeneraciones ya usadas.

### 5.4 Pregunta del borrador (también es la respuesta de E5, E6 y E7)

```json
{
  "id": "…",
  "position": 1,
  "type": "MULTIPLE_CHOICE",
  "difficulty": "MEDIUM",
  "statement": "¿Qué política sigue una pila para sacar elementos?",
  "options": ["FIFO", "LIFO", "Aleatoria", "Por prioridad"],
  "correct_option_index": 1,
  "review_status": "PENDING",
  "edited": false,
  "regenerations_used": 0,
  "regenerations_left": 3,
  "generation_failed": false,
  "failure_reasons": [],
  "source": {
    "document_id": "…",
    "document_name": "Apuntes de Estructuras de datos.pdf",
    "page_number": 2,
    "text": "Una pila sigue la política LIFO…",
    "instruction_suspect": false
  }
}
```

**Campos propios de cada tipo:**

| `type` | Campos propios | Reglas del servicio |
|---|---|---|
| `MULTIPLE_CHOICE` | `options`, `correct_option_index` | 4 opciones distintas de hasta 200 caracteres; índice desde 0, una sola correcta |
| `TRUE_FALSE` | `correct_answer` (booleano) | sin opciones |
| `SHORT_ANSWER` | `expected_answer` (texto) | una palabra, sin espacios, hasta 40 caracteres, presente en `source.text` |
| `OPEN_ANSWER` | `expected_answer` (texto) | respuesta guía de 20 a 1000 caracteres; la corrige el docente |
| `MATCHING` | `pairs` (lista de `{ left, right }`) | entre 2 y 8 pares; los elementos de cada lado, distintos entre sí |
| `ORDERING` | `ordered_items` (lista de textos) | entre 3 y 8 elementos distintos, en el orden correcto |
| `MISSING_WORD` | `text`, `gaps` (lista de `{ options, correct_index }`) | un `___` en `text` por hueco; entre 1 y 5 huecos; entre 2 y 4 opciones distintas por hueco y un índice existente |
| `NUMERIC` | `expected_value`, `tolerance` (números) | `tolerance` mayor o igual a 0 (0 si el valor es exacto); al generar, `expected_value` tiene que aparecer en `source.text` |
| `CLOZE` | `text`, `blanks` (lista de `{ type, points, … }`) | un `___` en `text` por hueco; entre 2 y 5 huecos; cada hueco es `MULTIPLE_CHOICE` (`options`, `correct_option_index`), `SHORT_ANSWER` (`expected_answer`) o `NUMERIC` (`expected_value`, `tolerance`), con las reglas de ese tipo; `points` mayor que 0 (el generador pone 1) |

> Los nombres son los del banco de teóricos (`ItemType`). Antes el generador usaba `SINGLE_WORD` y `ESSAY`; ver [`unificacion-tipos-generador.md`](unificacion-tipos-generador.md).

**Campos comunes:**

- `difficulty`: `EASY`, `MEDIUM` o `HARD`.
- `review_status`: `PENDING`, `APPROVED` o `DISCARDED`.
- `statement`: de 10 a 500 caracteres.
- `generation_failed: true`: la pregunta no se pudo generar. Solo se puede regenerar o descartar, y
  `failure_reasons` dice por qué.
- `source.instruction_suspect: true`: el fragmento parece traer instrucciones incrustadas. El front lo
  muestra como **alerta** al profesor; no es un error.

### 5.5 E5 y E6: cuerpos

**E5, editar.** Se manda el enunciado y los campos de respuesta del tipo. `type`, `difficulty`,
`position` y `source` no se pueden cambiar.

```json
{ "statement": "…", "options": ["…", "…", "…", "…"], "correct_option_index": 0 }
```

- Para `TRUE_FALSE` va `correct_answer`; para `SHORT_ANSWER` y `OPEN_ANSWER`, `expected_answer`; para `MATCHING`,
  `pairs`; para `ORDERING`, `ordered_items`; para `MISSING_WORD`, `text` y `gaps`; para `NUMERIC`,
  `expected_value` y `tolerance`; para `CLOZE`, `text` y `blanks` (la lista completa, con `type` y `points`
  de cada hueco; el tipo de un hueco se puede cambiar).
- Editar una pregunta aprobada o descartada la vuelve a `PENDING`.

**E6, revisar:**

```json
{ "review_status": "APPROVED" }
```

### 5.6 E10: material del curso

```json
{ "items": [ { "id": "…", "name": "Apuntes.pdf", "page_count": 12 } ] }
```

- Solo los documentos activos de la cohorte, ordenados por nombre.
- `id` es el `document_id` que acepta E1. Sale de la misma fuente que usa el generador.
- `page_count` es el tope de `page_to` en E1. El front lo usa para validar el rango antes de enviar.
- Lista vacía: el curso no tiene material. El front lo dice y no muestra el formulario del pedido.
- Material real: el generador lee los PDF del RAG cuando Tema 07 enciende
  `LLM_GENERATOR_MATERIAL_SOURCE=rag` (historia ref 5362). Nunca usa documentos retirados ni fragmentos
  marcados como sospechosos de traer instrucciones.
- Sin el material real del RAG, se prueba con los ids de `labs/html/generador-demo/material.json`.

---

## 6. Errores y qué hace el front

| Status | `error` | Dónde | Qué hace el front |
|---|---|---|---|
| 400 | `validation_error` | E1, E5, E6 y cualquier cuerpo o header mal formado | muestra `violations[]` si vienen; en E6, aprobar una pregunta con `generation_failed` |
| 401 | — | todos | Falta la identidad (sesión vencida o ausente): manda a iniciar sesión. No reintenta |
| 403 | `forbidden` | E1, E2, E3, E10 | Con sesión pero sin rol `PROFESSOR` activo en la cohorte: "No sos docente de este curso" |
| 404 | `not_found` o sin `error` | E3 a E9 | "El pedido o el borrador no existe". En E4 a E9 también cubre "no sos docente": el servicio no distingue los dos casos |
| 409 | `request_not_ready` | E4 | el pedido no está `READY`: vuelve al seguimiento |
| 409 | `draft_not_editable` | E5, E6, E7 | la versión está aprobada: ofrece abrir una versión nueva (E9) |
| 409 | `regeneration_limit_reached` | E7 | deshabilita "Regenerar" (trae `limit`) |
| 409 | `pending_questions` | E8 | resalta las preguntas de `pending_question_ids` |
| 409 | `retired_sources` | E8 | marca las de `affected_question_ids` y pide confirmar con `acknowledge_retired_sources: true` |
| 409 | `version_in_review_exists` | E9 | carga la versión que ya está en revisión |
| 422 | `idempotency_key_reused` | E1 | misma clave con otro cuerpo: genera una clave nueva y avisa |
| 429 | `quota_exceeded` | E1, E7 | "Llegaste al tope de pedidos de hoy". Usa `retry_after` o el header `Retry-After` (segundos) |
| 429 | `budget_exceeded` | E7 | "El generador no tiene presupuesto ahora" |
| 503 | `provider_unavailable` o sin `error` | E1 a E9 | "El generador no está disponible". La pregunta no cambia; se puede reintentar |
| 504 | — (lo responde el Gateway) | sobre todo E7 | el Gateway cortó a los 25 s. El front vuelve a leer el borrador (E4) para ver si la regeneración terminó igual, y no reintenta solo. Tema 07 aceptó esta estrategia; antes de usar un modelo real tiene que acotar la regeneración, hacerla asíncrona o pedir un timeout propio a Tema 01 🟡 |

---

## 7. Reglas para Tema 04

1. Se importan **solo** las preguntas con `review_status: APPROVED` de un borrador con
   `status: APPROVED`. Nada de un borrador `IN_REVIEW`.
2. La respuesta correcta (`correct_option_index`, `correct_answer`, `expected_answer`) y el `source`
   son **solo para el profesor**:
   - nunca llegan a la vista del alumno;
   - nunca se escriben en logs;
   - no se guardan en `localStorage` ni en `sessionStorage`.
3. El front no envía headers de identidad (`X-User-*`, `X-Service-*`, `X-Delegated-User`). La identidad
   la pone el Gateway.
4. El texto que devuelve el servicio (enunciados, fragmentos, `failure_detail`) se muestra como texto,
   nunca como HTML.
5. Tema 04 no llama a ningún proveedor de modelos ni reimplementa la generación.

---

## 8. Entornos 🟡

- **Requisitos del generador en cualquier entorno:** `LLM_GENERATOR_JOBS_ENABLED=true` y un modelo
  asignado a la función `generator`.
- **Desarrollo local:** con la demo de Tema 07 (`scripts/up.sh local generador-demo`), confirmado por
  Tema 07:
  - productor `real` con el modelo de prueba `fake-generator` (no gasta tokens);
  - material cargado desde `labs/html/generador-demo/material.json`;
  - cohorte de la demo: **`77777777-7777-7777-7777-777777777777`** (antes `2222…`; Tema 07 la cambió
    para que conviva con la demo del evaluador).
- **Servidor compartido:** Tema 07 define al desplegar si lo enciende, con qué productor y quién asigna
  el modelo. También sube ahí el cupo diario (`LLM_GENERATOR_JOBS_DAILY_QUOTA`, 3 por defecto) a un
  valor que todavía no informó.
- **Cupo:** los pedidos rechazados y los repetidos (misma `Idempotency-Key`) no consumen cupo. Falta
  confirmar si lo consume un pedido que termina en `FAILED`.

---

## 9. Conversión al banco de ítems de Tema 04

El front da de alta cada pregunta aprobada con `POST /api/theoretical-challenge/items`, con el cuerpo
`{ statement, type, payload, criterion, reason, origin }`:
- `payload` es lo que ve el alumno;
- `criterion` es la clave de corrección, que el alumno no ve;
- `origin` dice de qué pregunta generada sale el ítem (sección 9.1).

| Generador | Ítem de Tema 04 | `payload` | `criterion` |
|---|---|---|---|
| `MULTIPLE_CHOICE` | `MULTIPLE_CHOICE` | `{ "options": [<options>] }` | `{ "correct_index": <correct_option_index> }` |
| `TRUE_FALSE` | `TRUE_FALSE` | `{}` | `{ "correct_value": <correct_answer> }` |
| `SHORT_ANSWER` | `SHORT_ANSWER` | `{}` | `{ "answers": [<expected_answer>] }` |
| `OPEN_ANSWER` | `OPEN_ANSWER` | `{ "instructions": <statement> }` | `{ "rubric": <expected_answer> }` |
| `MATCHING` | `MATCHING` | `{ "left": [<cada left>], "right": [<cada right, en otro orden>] }` | `{ "pairs": [<pairs>] }` |
| `ORDERING` | `ORDERING` | `{ "items": [<ordered_items, en otro orden>] }` | `{ "order": [<ordered_items>] }` |
| `MISSING_WORD` | `MISSING_WORD` | `{ "text": <text>, "gaps": [{ "options": [<options>] }] }` | `{ "gaps": [{ "correct_index": <correct_index> }] }` |
| `NUMERIC` | `NUMERIC` | `{}` | `{ "expected_value": <expected_value>, "tolerance": <tolerance> }` |
| `CLOZE` | `CLOZE` | `{ "text": <text>, "blanks": [{ "payload": <payload del hueco> }] }` | `{ "total_points": <suma de points>, "blanks": [{ "type": <type>, "points": <points>, "criterion": <criterion del hueco> }] }` |

- `statement` pasa igual en todos los tipos.
- **Lo que no se importa:**
  - `difficulty`, porque el ítem no tiene ese campo;
  - `source`, que fue solo para la revisión;
  - los datos de la revisión.
- **`OPEN_ANSWER`:** exige una consigna (`payload.instructions`). Como el generador solo da el
  enunciado, se usa el enunciado como consigna, y la respuesta guía queda como rúbrica del profesor.
- **`CLOZE`:** el `payload` y el `criterion` de cada hueco salen de la fila de su tipo en esta misma
  tabla (`MULTIPLE_CHOICE`, `SHORT_ANSWER` o `NUMERIC`). `total_points` no viaja en el borrador: es la
  suma de los `points`, y el banco exige que coincidan. El banco no controla que haya un `___` por hueco;
  el generador sí.

### 9.1 Importación sin duplicados

> Es un cambio del back de Tema 04 (pendiente, con HU propia). No cambia nada del lado de Tema 07.

**Problema:** hoy `POST /items` crea un ítem nuevo en cada llamada. Un doble clic, un reintento por un
corte de red o apretar "Importar" dos veces dejaría la misma pregunta repetida en el banco.

**Decisión:** cada ítem importado guarda su origen, y el back no crea dos ítems con el mismo origen para
el mismo profesor.

```json
{
  "statement": "¿Qué política sigue una pila para sacar elementos?",
  "type": "MULTIPLE_CHOICE",
  "payload": { "options": ["FIFO", "LIFO", "Aleatoria", "Por prioridad"] },
  "criterion": { "correct_index": 1 },
  "origin": { "generation_request_id": "…", "position": 1 }
}
```

- **La clave es `generation_request_id` + `position`, no el `id` de la pregunta.** Tema 07 le asigna un
  `id` nuevo a cada pregunta en cada versión del borrador (`ReviewDraft.createNextVersion`). La posición
  no se puede cambiar, así que identifica a la misma pregunta en todas las versiones.
- **Respuestas de `POST /items`:**

  | Caso | Respuesta |
  |---|---|
  | Origen nuevo para ese profesor | `201` con el ítem creado |
  | Origen ya importado por ese profesor | `200` con el ítem que ya existía. No se crea otro y no se modifica el existente |
  | Sin `origin` (alta manual) | igual que hoy, `201` |
  | `origin` incompleto o con `position` menor que 1 | `400` |

- **Dos importaciones simultáneas:** las resuelve un índice único en la base. La que llega segunda
  recibe el ítem de la primera.
- **Ítem borrado:** el índice solo mira los ítems no borrados (`deleted_at IS NULL`). Si el profesor
  borró un ítem importado, puede volver a importarlo.

**Cómo importa el front:**
1. Un `POST /items` por cada pregunta `APPROVED` del borrador `APPROVED`, en orden de `position`.
2. Al terminar, muestra un resumen: cuántas se crearon, cuántas ya estaban importadas y cuáles fallaron,
   con el motivo.
3. Si se cortó a mitad de camino, el profesor vuelve a apretar "Importar". Las que ya estaban responden
   `200` y se crean solo las que faltan. Por eso no hace falta un endpoint de importación en lote.

**Versiones posteriores del borrador:** un ítem ya importado **no se actualiza** desde una versión nueva
del borrador.

Ejemplo:
1. El profesor importa la versión 1.
2. Abre la versión 2 en Tema 07, corrige la pregunta 3 y la aprueba.
3. Vuelve a importar. La pregunta 3 responde `200` con el ítem de la versión 1, y el front avisa: "La
   pregunta 3 ya estaba importada; si querés cambiarla, editala en tu banco".
4. Una pregunta que en la versión 1 estaba descartada y en la 2 está aprobada sí se crea, porque esa
   posición nunca se importó.

Por qué se saltea en vez de actualizar:
- Una vez importada, la pregunta es de Tema 04. Puede estar en desafíos o en intentos de alumnos, y el
  banco tiene su propia edición con versiones.
- Si la versión nueva pisara el ítem, se perderían los cambios que el profesor hizo en el banco.
- Tampoco habría una regla clara para una pregunta descartada en la versión nueva: ¿se borraría del
  banco?

---

## 10. Compatibilidad

- **No rompe (Tema 07 puede hacerlo sin avisar antes):**
  - agregar campos opcionales;
  - agregar un `type` de pregunta;
  - agregar un valor de `failure_code` o de `error`.

  Tema 04 los ignora o los muestra como "no soportado".
- **Rompe (se avisa a Tema 04 antes de mergear):**
  - renombrar o quitar un campo;
  - cambiar cómo se indica la respuesta correcta;
  - cambiar rutas, status o códigos `error` existentes;
  - volver obligatorio un campo opcional.
- Cualquier cambio de estos endpoints se refleja en `docs/contracts/llm-service.openapi.yaml` de
  `tpi-llm`, que es la fuente de verdad de la forma del cable.
- **Canal de avisos (acordado con Tema 07):** un aviso en `tpi-llm/docs/contracts/equipos/`, como se
  hizo con el RAG, y el cambio reflejado en el OpenAPI.
