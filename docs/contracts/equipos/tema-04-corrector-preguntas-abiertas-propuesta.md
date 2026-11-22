# Contrato Tema 04 ↔ Tema 07: corrector de preguntas abiertas

> **Estado: acordado (2026-10-16).** LLM-EP12-H01 · T2 (ref 7729). La operación ya está en el contrato
> ejecutable, [`llm-service.openapi.yaml`](../llm-service.openapi.yaml): llegó en la 3.14.0 y el camino
> con IA (LLM-EP12-H02 · ref 7730) se sumó en la 3.18.0; este archivo es la vista
> narrativa del acuerdo y el YAML manda sobre la forma de los campos.
> **Base:** `tpi-llm` `develop` en `74c719b5` y `tpi-theoristcal-challenge` `develop` en `f8a1b00`.
> **Alcance de esta versión:** el camino **sin IA** (LLM-EP12-H01). El camino con IA (LLM-EP12-H02)
> **suma campos opcionales** a esta misma operación, sin cambiar lo que ya existe, y la caída por
> bolsa agotada (L7) no agrega campos: reusa `needs_review` (sección 8).
> El contrato del generador de preguntas con Tema 04 sigue en
> [`tema-04-desafios-teoricos.md`](tema-04-desafios-teoricos.md) y no cambia.
>
> **Actualización 2026-10-23 (OpenAPI 4.15.0, aditivo):** acordado por Discord entre LLM y Teóricos,
> con visto bueno total de LLM
> ([registro](../../registro/2026-10-23-g03-corrector-con-rubrica-del-docente.md)). El camino con IA
> deja de decidir por similitud de embeddings y **evalúa con la rúbrica del docente**
> (`grading_instructions`). Se suman `score`, `justification`, `prompt_version`, `model` y `ai_outcome`,
> que distingue una falla técnica (`UNAVAILABLE`) de una IA que no correspondía (`NOT_APPLIED`). El
> modelo del corrector pasa a ser el de la función `OPEN_ANSWER_GRADER`.
>
> **Actualización 2026-10-24 (OpenAPI 4.18.0, aditivo):** LLM publica el catálogo de rúbricas
> predefinidas (`GET /api/llm/v1/open-answer-rubrics`, sección 4.7,
> [registro](../../registro/2026-10-24-g03-rubricas-predefinidas.md)). Lo llama el editor de preguntas
> del docente; el back de Tema 04 no cambia.
>
> **Actualización 2026-10-24 (OpenAPI 4.21.0, aditivo):** LLM publica el asistente de rúbricas
> (`POST /api/llm/v1/courses/{course_cohort_id}/open-answer-rubric-suggestions`, sección 4.8,
> [registro](../../registro/2026-10-24-g03-asistente-de-rubricas.md)). También lo llama el editor de
> preguntas del docente; el back de Tema 04 no cambia.
>
> **Actualización 2026-10-29 (OpenAPI 4.32.0, aditivo, y 4.33.0, cambia un status de error):** pedido de Teóricos para la
> migración a multi-organización. La 4.32.0 declara `organization_id` en la query de la corrección
> (sección 4.1). La 4.33.0 separa las dos respuestas de la guarda de organización: el `404` uniforme
> queda para "la cohorte no es de esa organización" y "operación apagada", y una caída de Cursos al
> verificar una cohorte nueva pasa a ser `503` con `Retry-After`, que Tema 04 reintenta en el próximo
> barrido (sección 6).
>
> **Actualización 2026-10-31 (OpenAPI 4.36.0, aditivo, entra con el código):** la rúbrica pasa a
> **criterios con nombre, descripción y peso**, como en prácticos
> ([registro](../../registro/2026-10-31-g03-rubricas-con-criterios-y-peso.md)). El pedido suma
> `criteria` (sección 4.2) y la respuesta, `criteria_scores` (sección 4.3). Con criterios, LLM calcula el
> total ponderado y decide `correct`; `grading_instructions` queda como instrucción general. Las rúbricas
> guardadas para reutilizar viven en Tema 04 y no pasan por este contrato. Un pedido sin `criteria` no
> cambia.
>
> **Actualización 2026-11-10 (OpenAPI 4.71.0, aditivo):** el pedido suma `teacher_context`, una
> aclaración del docente para el **re-análisis** de la sugerencia
> ([registro](../../registro/2026-11-10-g03-reanalisis-con-aclaracion-del-docente.md)). Solo la usa el
> camino con IA; sin ella el pedido se corrige exactamente igual que antes (sección 4.2).

---

## 1. Alcance

| Parte | Responsable |
|---|---|
| Corregir las preguntas de los cuatro tipos objetivos (opción múltiple, V/F, respuesta corta, etc.) | Tema 04, con su motor actual, sin IA |
| Sugerir si una respuesta **abierta** (`OPEN_ANSWER`) está bien o mal, con el motivo | Tema 07 (`llm-service`), con esta operación |
| Decidir la nota | **El docente**, siempre, desde la cola de corrección de Tema 04 |

- El resultado es una **sugerencia** (`correct` verdadero o falso). Con la rúbrica del docente (camino
  con IA) suma un puntaje parcial sugerido, `score`, de 0 a 1. Ninguno de los dos es una nota.
- Ningún camino **da un veredicto final**: toda respuesta sale con `needs_review: true`.
- Tema 07 no guarda la respuesta del alumno ni el resultado: el pedido trae todo lo necesario, incluida
  la rúbrica del docente. Tema 04 conserva la versión de la pregunta, la sugerencia y la decisión del
  docente.
- **Fuera de este contrato:** la corrección de los tipos objetivos, el evaluador del uso de IA (EP-06),
  el generador (EP-11) y las pantallas.

---

## 2. Flujo

1. El alumno entrega. La evaluación queda `DEFERRED` porque tiene al menos un ítem `OPEN_ANSWER`.
2. **Fuera del camino del alumno** (desde su propia cola diferida), el back de Tema 04 pide una
   corrección por cada respuesta abierta pendiente.
3. Tema 07 obtiene el material de referencia (sección 5), mide la cobertura y, en un curso con IA,
   evalúa la respuesta con la rúbrica del docente. Responde la sugerencia.
4. Tema 04 guarda la sugerencia en la respuesta pendiente y la muestra en la cola del docente (HU36).
5. El docente acepta o cambia la nota; la decisión queda en el historial (HU34).
6. Si Tema 07 no responde o devuelve error, la respuesta queda en la cola manual, sin nota sugerida.

El alumno nunca espera esta llamada: por eso es sincrónica (sección 4.4) y no hace falta un evento.

---

## 3. Autorización

- **Quién llama:** el back de Tema 04, como servicio `theoretical-challenge-service`, con token de
  servicio por `client_credentials` (`audience: llm-service`).
- **Scope nuevo:** `llm.open-answer.grade`.
  - Tema 07 lo suma a sus `offers` en `tpi-integration.yml`.
  - Tema 04 lo suma a sus `needs` en `tpi-integration.yml`.
  - Identidad (Tema 01) da de alta el scope para `theoretical-challenge-service`.
- El Gateway inyecta `X-Principal-Type: service`, `X-Service-Id` y `X-Service-Scopes`. Tema 04 no
  envía esos headers ni ninguna identidad de usuario.
- **El pedido no lleva datos del alumno** (HU91 · CA4): ni id, ni nombre, ni intento.
- No se valida al docente: la operación no actúa en nombre de una persona.

---

## 4. Operación

### 4.1 Ruta y headers

`POST /api/llm/v1/courses/{course_cohort_id}/open-answer-corrections`

| Header | Obligatorio | Regla |
|---|---|---|
| `Authorization` | sí | `Bearer <token de servicio>` |
| `Idempotency-Key` | sí | UUID. Una clave por respuesta a corregir (sección 4.5) |
| `Content-Type` | sí | `application/json` |
| `X-Request-Id` y `traceparent` | sí | Se propagan a logs y métricas |

| Query | Obligatorio | Regla |
|---|---|---|
| `organization_id` | no | UUID de la organización dueña de la cohorte, tomado del contenido persistido, nunca de un valor por defecto. Solo se compara con `X-Organization-Id`, que el Gateway escribe desde el claim firmado del token de servicio. |

**Guarda de organización.** El servicio requiere un `X-Organization-Id` válido. Si falta, responde 403
`organization-required`; si la query no coincide, 403 `organization-mismatch`; si no es un UUID válido,
400 `organization-malformed`. Los errores son `application/problem+json`. Antes de la corrección, Tema 07
confirma que la cohorte pertenece a la organización del header:

1. Si la cohorte ya está registrada en Tema 07, compara con la dueña registrada. No consulta a Cursos.
2. Si no está registrada, le pregunta a Cursos y, si Cursos confirma, la registra con esa
   organización.

| Caso | Respuesta |
|---|---|
| La organización es la dueña | Sigue a la corrección |
| La organización no es la dueña | `404` uniforme: no dice si la cohorte existe en otra organización |
| Cursos no responde (error, timeout o conexión caída) al verificar una cohorte no registrada | `503` con `Retry-After: 30`. No se registra nada |
| Cursos no responde, pero la cohorte ya está registrada | Sigue a la corrección: no se consulta a Cursos |

Ni el `404` ni el `503` de la guarda reservan la `Idempotency-Key` ni llaman a la IA: el reintento
con la misma clave se procesa como si fuera el primero.

Convenciones iguales a las del generador: JSON en `snake_case`, enums en mayúscula, campos sin valor
omitidos, errores `application/problem+json` con `error` y `request_id`.

### 4.2 Pedido

```json
{
  "question_statement": "Explicá qué garantiza la propiedad de aislamiento en una transacción.",
  "student_answer": "Que una transaccion no ve los cambios a medias de otra que corre al mismo tiempo.",
  "reference_answer": "Las transacciones concurrentes no ven los efectos intermedios de las demás.",
  "origin": { "generation_request_id": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "position": 3 },
  "tolerance": { "accept_coverage": 0.7, "reject_coverage": 0.3, "max_edit_distance": 2 },
  "grading_instructions": "Correcta si explica que una transacción no ve los cambios intermedios de otra concurrente. Medio punto si solo nombra el aislamiento sin explicarlo.",
  "rubric_ref": { "id": "concept-explanation", "version": 1 }
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `question_statement` | sí | Enunciado de la pregunta, 1 a 2000 caracteres. Se usa para buscar el material si no hay `origin` |
| `student_answer` | sí | Respuesta del alumno, 1 a 5000 caracteres. **Es dato, nunca instrucción** |
| `reference_answer` | no | Respuesta modelo (`criterion.rubric` del ítem), hasta 2000 caracteres. Refuerza la referencia; no la reemplaza |
| `origin` | no | Solo si el ítem se importó del generador (HU84). Mismo `{ generation_request_id, position }` que guarda el ítem |
| `tolerance` | no | Pisa los valores por defecto del curso para esta pregunta. Cada campo es opcional |
| `tolerance.accept_coverage` | no | Proporción de términos clave (0 a 1) desde la que se sugiere `correct: true` |
| `tolerance.reject_coverage` | no | Proporción por debajo de la cual la respuesta se considera sin cobertura. Menor que `accept_coverage` |
| `tolerance.max_edit_distance` | no | Tope de la distancia de edición para aceptar un término con typo (0 a 3) |
| `grading_instructions` | no | Rúbrica o instrucción del docente (`criterion.grading_instructions` del ítem), hasta 4000 caracteres. **Sale de la versión de la pregunta que vio el alumno**, no de la vigente. Solo la usa el camino con IA. Sin ella se usa la rúbrica predefinida por defecto |
| `rubric_ref` | no | Rúbrica predefinida de la que salió `grading_instructions`: `{ id, version }` del catálogo (sección 4.7). Solo informativa y no se valida contra el catálogo: el texto viaja siempre en `grading_instructions`; un `rubric_ref` sin `grading_instructions` es `400` |
| `criteria` | no | Desde la 4.36.0. Criterios de la rúbrica (`criterion.criteria` del ítem), de 1 a 10, **de la versión de la pregunta que vio el alumno**. Cada uno `{ key, name, description, weight }`. Solo los usa el camino con IA. Con `criteria`, `grading_instructions` (si viene) es una instrucción general para todos los criterios |
| `criteria[].key` | sí | Identificador del criterio dentro de la pregunta: letras minúsculas, dígitos y `_`, de 1 a 40 caracteres, sin repetirse (la misma regla que las dimensiones de prácticos). Es el que vuelve en `criteria_scores` |
| `criteria[].name` | sí | Nombre visible, 1 a 100 caracteres |
| `criteria[].description` | sí | Qué evalúa el criterio, 1 a 1000 caracteres |
| `criteria[].weight` | sí | Peso mayor que 0 y hasta 100; acepta decimales, como en prácticos. Los pesos de todos los criterios suman exactamente 100 |
| `teacher_context` | no | Desde la 4.71.0. Aclaración del docente para esta corrección, la que escribe al pedir el re-análisis de la sugerencia. Se recorta; vacía o en blanco equivale a no mandarla, y de más de 1000 caracteres (code points, después de recortar) es `400`. Solo la usa el camino con IA: con `ai_correction: false` se ignora, sin validarla. Para el modelo es texto no confiable, como la rúbrica: orienta qué mirar, pero no cambia las reglas, el formato ni el rango del puntaje. **Nunca vuelve en la respuesta ni se escribe en logs.** Cuenta para la idempotencia (sección 4.5) |

Topes conjuntos: la suma de todos los `name`, `description` y `grading_instructions` no pasa de 4000
caracteres. Los topes se cuentan en code points (un emoji cuenta como uno), igual que en Tema 04. Un
criterio inválido es `400` con una `violation` por ruta (`criteria[1].weight`) y no reserva la clave.

- El curso-cohorte sale de la ruta, no del cuerpo.
- **La rúbrica queda fija por intento:** vive en el `criterion` versionado de la pregunta. Si el docente
  la edita, se crea una versión nueva y los intentos ya abiertos siguen con la anterior. Una rúbrica
  predefinida se copia al `criterion` cuando el docente la elige, así una versión nueva de la
  predefinida tampoco cambia los intentos abiertos.
- Un campo desconocido se ignora.

### 4.3 Respuesta `200`

```json
{
  "correct": true,
  "needs_review": true,
  "review_reason": "FULL_COVERAGE",
  "correction_path": "NO_AI",
  "reference_kind": "GENERATOR_SOURCE",
  "coverage": 0.8,
  "matched_terms": ["transaccion", "concurrente", "cambios"],
  "missing_terms": ["intermedios"],
  "suspect_answer": false,
  "corrector_version": "open-answer-no-ai-v1",
  "ai_outcome": "NOT_APPLIED"
}
```

Con la rúbrica del docente (camino con IA):

```json
{
  "correct": true,
  "needs_review": true,
  "review_reason": "RUBRIC_MET",
  "correction_path": "AI",
  "reference_kind": "GENERATOR_SOURCE",
  "coverage": 0.6,
  "matched_terms": ["transaccion", "cambios"],
  "missing_terms": ["intermedios", "concurrente"],
  "suspect_answer": false,
  "corrector_version": "open-answer-ai-v2",
  "ai_outcome": "APPLIED",
  "score": 1.0,
  "justification": "Explica que una transacción no ve los cambios a medias de otra concurrente.",
  "prompt_version": "open-answer-rubric-v1",
  "model": "openai/gpt-oss-120b"
}
```

| Campo | Qué significa |
|---|---|
| `correct` | Sugerencia: la respuesta parece correcta. **No es una nota** |
| `needs_review` | Siempre `true`: el docente tiene que confirmar. Solo una respuesta guardada antes de la 4.15.0 con `JUDGED_CONFIDENT` puede traer `false` |
| `review_reason` | `FULL_COVERAGE`, `PARTIAL_COVERAGE`, `NO_COVERAGE` o `NO_SUPPORT` sin IA; con la rúbrica, los de la segunda tabla |
| `correction_path` | Qué camino resolvió: `NO_AI` o `AI` (solo con `ai_outcome: APPLIED`) |
| `ai_outcome` | Qué pasó con la IA: `APPLIED`, `NOT_APPLIED` o `UNAVAILABLE` (tabla de abajo). Ausente en respuestas guardadas antes de la 4.15.0 |
| `score` | Puntaje sugerido por la rúbrica, de 0 a 1. Solo con `APPLIED`. **No es una nota** |
| `justification` | Por qué la rúbrica se cumple o no. Solo con `APPLIED`. **Solo para el docente** (sección 7) |
| `prompt_version` y `model` | Versión del prompt base de Tema 07 y modelo que produjeron el resultado. Solo con `APPLIED` |
| `criteria_scores` | Desde la 4.36.0. Desglose por criterio: `[{ key, name, weight, score, justification }]`, en el orden del pedido. Solo con `APPLIED` y si el pedido trajo `criteria`. `score` de cada criterio va de 0 a 1. **Solo para el docente** (sección 7) |
| `reference_kind` | De dónde salió el material: `GENERATOR_SOURCE` (por `origin`), `STATEMENT_SEARCH` (búsqueda por enunciado) o `NONE` |
| `coverage` | Proporción de términos clave presentes en la respuesta, de 0 a 1. Ausente si `NO_SUPPORT` |
| `matched_terms` y `missing_terms` | Términos clave hallados y faltantes, normalizados. **Solo para el docente** (sección 7) |
| `suspect_answer` | `true` si la respuesta parece traer instrucciones dirigidas a un modelo (sección 4.6). No cambia `correct` ni `review_reason` |
| `corrector_version` | Versión de las reglas. Un cambio de reglas es una versión nueva; no recalcula lo anterior |

| `review_reason` | Cuándo | `correct` |
|---|---|---|
| `FULL_COVERAGE` | `coverage` ≥ `accept_coverage` | `true` |
| `PARTIAL_COVERAGE` | `coverage` entre los dos umbrales: posible paráfrasis que las reglas no reconocen | `false` |
| `NO_COVERAGE` | `coverage` < `reject_coverage`, o la respuesta no llega al mínimo de longitud o de términos distintos | `false` |
| `NO_SUPPORT` | No hay material de referencia que respalde la pregunta | `false` |

Camino con IA (desde la 4.15.0), para toda respuesta de un curso con IA, con la rúbrica del docente:

| `review_reason` | Cuándo | `correct` | `needs_review` |
|---|---|---|---|
| `RUBRIC_MET` | La respuesta cumple la rúbrica | `true` | `true` |
| `RUBRIC_NOT_MET` | La respuesta no cumple la rúbrica; `score` puede reconocer una parte | `false` | `true` |

`coverage`, `matched_terms` y `missing_terms` siguen siendo los del camino sin IA, para el docente.

**Con `criteria` (desde la 4.36.0):** el modelo puntúa cada criterio de 0 a 1 sin conocer los pesos, y
Tema 07 calcula el resto:

- `score` = suma de `weight × score del criterio` / 100, **sin redondear**;
- `correct` = `score` redondeado a un decimal (mitad hacia arriba) ≥ 0,6. O sea: desde 0,55 es
  `RUBRIC_MET` y por debajo `RUBRIC_NOT_MET`. El umbral es configuración de Tema 07;
- `prompt_version` es `open-answer-rubric-v2` y `corrector_version`, `open-answer-ai-v3`;
- si al modelo le falta algún criterio, trae uno de más o un puntaje fuera de rango, la salida es
  inválida: `ai_outcome: UNAVAILABLE`, como cualquier salida inválida.

Ejemplo (pesos 60 y 40):

```json
{
  "correct": true,
  "review_reason": "RUBRIC_MET",
  "correction_path": "AI",
  "ai_outcome": "APPLIED",
  "score": 0.72,
  "corrector_version": "open-answer-ai-v3",
  "prompt_version": "open-answer-rubric-v2",
  "criteria_scores": [
    { "key": "concepto", "name": "Concepto", "weight": 60, "score": 0.9, "justification": "Explica bien el aislamiento." },
    { "key": "ejemplo", "name": "Ejemplo", "weight": 40, "score": 0.45, "justification": "El ejemplo es incompleto." }
  ]
}
```

(Se omiten los campos que no cambian.)

`SEMANTIC_MATCH`, `SEMANTIC_MISMATCH`, `JUDGED_CONFIDENT` y `JUDGED_LOW_CONFIDENCE` (similitud y juez,
3.18.0 a 4.14.0) ya no se producen. Pueden llegar en una respuesta guardada antes por idempotencia.

| `ai_outcome` | Cuándo | Qué hace Tema 04 |
|---|---|---|
| `APPLIED` | La IA corrigió con la rúbrica | Muestra la sugerencia al docente |
| `NOT_APPLIED` | La IA no correspondía: curso sin IA, IA apagada o respuesta sospechosa. Es una decisión, no una falla | Muestra la sugerencia sin IA; la confirma el docente |
| `UNAVAILABLE` | La IA debía corregir y no pudo: proveedor, plazo, salida inválida, bolsa o cuota agotadas, o no se pudo confirmar si el curso usa IA. **No dice cuál** | **Nunca la asienta sin el docente.** Muestra la sugerencia sin IA y puede volver a pedirla (sección 4.5) |

Un valor desconocido de `ai_outcome` se trata como `UNAVAILABLE`.

### 4.4 Tiempo de respuesta

- Objetivo: menos de 300 ms por pregunta. El camino sin IA solo ejecuta código y lee el material.
- El API Gateway corta a los 25 s. Como Tema 04 llama desde su cola diferida, un corte no afecta al
  alumno: la respuesta queda en la cola manual y se puede reintentar con la misma clave.
- Con IA, todo el camino corre dentro de un plazo de Tema 07 (15 s por defecto, siempre por debajo de
  los 25 s): si el modelo no alcanza a responder dentro de él, la respuesta sale sin IA con
  `ai_outcome: UNAVAILABLE` y `needs_review: true`. Así el camino con IA no debería llegar al corte del
  API Gateway.

### 4.5 Idempotencia

- Tema 07 **guarda la respuesta** bajo la clave, en su registro de idempotencia compartido (el mismo
  que usa el tutor). La clave es única por servicio que llama: dos servicios distintos pueden usar la
  misma clave sin pisarse.
- La misma clave con el mismo cuerpo devuelve **la respuesta guardada**, aunque el material haya
  cambiado después. No vuelve a calcular.
- La misma clave con otro cuerpo responde `422` `idempotency_key_reused`.
- `teacher_context` entra al cuerpo comparado **ya recortado** (desde la 4.71.0): otra aclaración es otro
  cuerpo, pero una que solo cambia los espacios de los bordes, una en blanco frente a ninguna, o
  cualquiera con `ai_correction: false`, son el mismo pedido. Para un re-análisis con otra aclaración,
  Tema 04 usa otra clave.
- La misma clave mientras el primer pedido sigue en curso responde `409` `request_in_progress`.
- Un pedido rechazado (`400`) no reserva la clave: se puede corregir y reenviar con la misma.
- **Una respuesta con `ai_outcome: UNAVAILABLE` no se guarda bajo la clave** (desde la 4.15.0). Un
  reintento con la misma clave vuelve a intentar con IA, así una falla técnica no queda fijada. Las
  respuestas `APPLIED` y `NOT_APPLIED` sí se guardan.
- **Recomendación para Tema 04:** derivar la clave de la respuesta a corregir (por ejemplo, un UUID
  v5 a partir del `evaluation_item_id`). Así un reintento usa la misma clave sin guardarla aparte.
- Con el camino con IA, esto evita volver a pagar el modelo ante un reintento de una corrección que ya
  salió bien.

### 4.6 Respuesta con intento de inyección

La respuesta del alumno es dato, nunca instrucción. Tema 07 la revisa con los mismos dos detectores
que usa para el texto del docente en el generador:

- **delimitadores falsos** que simulan roles o turnos de un chat (por ejemplo, `### system:`);
- **contenido codificado** que se decodifica a texto legible (por ejemplo, base64).

No se usa la lista de frases del tutor ("solución completa", "ignore previous instructions"…),
porque en un examen un alumno puede escribirlas con todo derecho, por ejemplo en un curso de
seguridad.

Si alguno detecta algo:

- **el pedido no se rechaza** y la respuesta se corrige igual: el docente la tiene que ver;
- la cobertura, `correct` y `review_reason` se calculan como siempre;
- la respuesta trae `suspect_answer: true`, para que el docente sepa por qué mirarla con atención.

En el camino sin IA ningún modelo lee la respuesta, así que una inyección no puede cambiar el
resultado. Una respuesta sospechosa tampoco se manda al modelo del camino con IA: sale con el
resultado sin IA y `ai_outcome: NOT_APPLIED`.

En el camino con IA, el prompt separa tres capas: el prompt base de Tema 07 (con sus defensas y el
formato de respuesta), la rúbrica del docente y la respuesta del alumno, delimitada y tratada solo como
dato. La salida del modelo se valida contra su formato; una salida inválida es `UNAVAILABLE`.

### 4.7 Rúbricas predefinidas

`GET /api/llm/v1/open-answer-rubrics` (OpenAPI 4.18.0) devuelve el catálogo de rúbricas predefinidas
del corrector, versionado en el código de LLM (D5).

- **Quién llama:** el editor de preguntas abiertas del docente, por el API Gateway, con la identidad de
  usuario que inyecta el Gateway. Acepta los roles `GESTOR`, `PROFESSOR`, `PROFESSOR_READ_ONLY`,
  `TEACHER`, `DOCENTE` y `ADMIN`; un alumno o un servicio sin usuario recibe `403`. El back de Tema 04
  no la llama ni necesita un scope nuevo.
- **Cómo se usa:** el docente elige una rúbrica, el front copia su `grading_instructions` y su
  `{ id, version }` al `criterion` del ítem y el docente puede editar el texto antes de guardar. Desde
  ahí todo sigue igual: Tema 04 manda el texto en `grading_instructions` y la referencia en `rubric_ref`.
- **Versiones:** solo se lista la versión vigente de cada rúbrica. Cambiar el texto sube la versión y un
  `id` nunca se reutiliza. Como el texto queda copiado en la pregunta, una versión nueva no cambia las
  preguntas que ya la eligieron.
- **Por defecto:** la marcada con `default: true` (`general-criteria`) es la que usa el corrector cuando
  la pregunta no trae `grading_instructions`.
- Las rúbricas son criterio del docente: nunca llegan al alumno (regla 3 de la sección 7).
- Apagada salvo `llm.open-answer.enabled=true`, como la corrección: sin el interruptor responde `404`.

```json
{
  "rubrics": [
    {
      "id": "general-criteria",
      "version": 1,
      "title": "Criterio general",
      "description": "Para cualquier pregunta abierta. Es la que se usa si la pregunta no tiene rúbrica.",
      "grading_instructions": "La respuesta es correcta si responde lo que pide el enunciado, ...",
      "default": true
    }
  ]
}
```

| `id` | Para qué |
|---|---|
| `general-criteria` (por defecto) | Cualquier pregunta abierta: responde lo que pide el enunciado, sin errores conceptuales |
| `concept-explanation` | Explicar un concepto, no solo nombrarlo |
| `definition-elements` | Definir algo con sus elementos esenciales |
| `comparison` | Comparar dos conceptos: al menos una semejanza y una diferencia |
| `applied-example` | Dar un ejemplo propio que aplique bien el concepto |
| `process-steps` | Describir los pasos de un proceso en orden |

### 4.8 Asistente de rúbricas

`POST /api/llm/v1/courses/{course_cohort_id}/open-answer-rubric-suggestions` (OpenAPI 4.21.0) sugiere una
rúbrica para una pregunta abierta. Es la asistencia a pedido que pidió la cátedra: nunca bloquea al docente.

- **Quién llama:** el editor de preguntas del docente, por el API Gateway, con la identidad del usuario.
  Solo un docente del curso con permiso de edición, o un ADMIN. El back de Tema 04 no la llama.
- **Pedido:** `question_statement` (obligatorio, hasta 2000), `grading_instructions` (la rúbrica actual del
  docente, para mejorarla, hasta 4000) y `reference_answer` (hasta 2000). **Nunca respuestas de alumnos.**
- **Respuesta `200`:** `grading_instructions` (la rúbrica sugerida), `rationale` (qué propuso y por qué),
  `model` y `prompt_version`. Todo es solo para el docente y se muestra como texto.
- **Cómo se usa:** si el docente acepta, el front copia el texto a `criterion.grading_instructions`, y el
  docente puede editarlo. Una rúbrica sugerida no lleva `rubric_ref`, porque no sale del catálogo. LLM no
  guarda la sugerencia.
- **Sincrónico:** responde en el mismo pedido, con el plazo del camino con IA del corrector (15 s por
  defecto, menor que los 25 s del Gateway).
- **Modelo y cuota:** los de la función `generator`, como el asistente del evaluador del tutor.

| Status | `error` | Qué hace el editor |
|---|---|---|
| 400 | `validation_error` | Falta el enunciado o un texto supera su tope; `violations[]` sin repetir los textos |
| 401 | — | Sin identidad de usuario |
| 403 | — | No es docente del curso con permiso de edición |
| 404 | — | La operación está apagada (`llm.open-answer.enabled`) |
| 409 | `ai_disabled` | El curso no usa IA o el camino con IA está apagado: no hay asistencia, el docente escribe la rúbrica o elige una predefinida |
| 429 | `budget_exceeded` | La cuota está agotada: lo mismo que el 409 |
| 503 | — | El modelo no respondió a tiempo o con el formato pedido: se puede reintentar |

---

## 5. Material de referencia

Contra qué se corrige, en este orden:

1. **Con `origin`:** el fragmento fuente que respaldó esa pregunta en el borrador aprobado del
   generador (`generation_request_id` + `position`). Tema 07 lo lee de su propio borrador; Tema 04
   no tiene que mandarlo.
2. **Sin `origin`:** búsqueda en el RAG de la cohorte con `question_statement`
   (`reference_kind: STATEMENT_SEARCH`, desde la OpenAPI 4.17.1), solo en documentos activos y sin
   fragmentos con instrucciones embebidas. Se toman hasta 3 fragmentos. Si no encuentra nada, sale
   `NO_SUPPORT` como antes. Detalle en el
   [registro](../../registro/2026-10-23-g03-busqueda-por-enunciado.md):
   - **curso con IA y camino con IA encendido:** búsqueda vectorial con el modelo de embeddings del
     curso (cuenta en la cuota del corrector) y, si falla o no encuentra nada, léxica;
   - **curso sin IA, modo sin confirmar o camino con IA apagado:** solo léxica, sin ningún modelo.
3. Si hay `reference_answer`, sus términos se suman a los del fragmento, con un tope de 15 (los
   más repetidos): una rúbrica larga no puede diluir la cobertura hasta que ninguna respuesta la
   alcance.

> **Operación:** el material sale del generador. Con el corrector encendido hacen falta también
> `LLM_GENERATOR_JOBS_ENABLED=true` (borradores) y `LLM_GENERATOR_MATERIAL_SOURCE=rag` (material
> activo). Sin alguno de los dos, toda corrección sale `NO_SUPPORT` y el servicio lo avisa en el
> log al arrancar.

Reglas que no se negocian:

- **Nunca se busca con `student_answer`.** Una búsqueda guiada por la respuesta encuentra lo que el
  alumno dijo, no lo que la pregunta evaluaba.
- Solo material **activo** de la cohorte de la ruta: nada retirado, nada de otra cohorte.
- Un `origin` de otra cohorte, inexistente o con el documento retirado se trata como sin material:
  `NO_SUPPORT`. No responde error, para no revelar si el pedido existe en otro curso.
- Se excluyen los fragmentos marcados como sospechosos de traer instrucciones.

---

## 6. Errores

| Status | `error` | Cuándo | Qué hace Tema 04 |
|---|---|---|---|
| 400 | `validation_error` | Falta `Idempotency-Key`, falta `question_statement` o `student_answer`, un campo excede su tope, `tolerance` inconsistente u `origin` incompleto. Trae `violations[]` | Lo registra como error propio. La respuesta queda en la cola manual |
| 401 | — | Sin identidad autenticada | Revisa el token. Cola manual |
| 403 | — | Servicio no confiable o sin `llm.open-answer.grade` | Revisa el alta del scope. Cola manual |
| 404 | `not_found` | La operación está apagada (interruptor de la sección 9), o la cohorte no pertenece a la organización (sección 4.1). Es la misma respuesta en todos los casos y es **definitiva** | No reintenta. Cola manual |
| 409 | `request_in_progress` | Misma clave mientras el primer pedido sigue en curso | Reintenta más tarde con la misma clave |
| 422 | `idempotency_key_reused` | Misma clave con otro cuerpo | Revisa cómo deriva la clave. Cola manual |
| 503 | `dependency_unavailable` | Cursos no pudo verificar la organización de una cohorte que Tema 07 todavía no registró. Trae `Retry-After` (segundos), `retry_after` con el mismo valor, `code: SERVICE_UNAVAILABLE` y `params.dependency: courses`. Es **pasajero** | Deja la respuesta pendiente y la reintenta en el próximo barrido, con la misma clave |

Una falla técnica nunca se convierte en un resultado: el `404` es solo para lo que no va a cambiar
reintentando, y la caída de Cursos sale como `503`. Cualquier otro 4xx o 5xx se trata igual: la
respuesta queda en la cola manual, o pendiente si Tema 04 reintenta los 5xx, **nunca con una nota
inventada** (HU91 · CA3).

---

## 7. Reglas para Tema 04

1. `correct` es una **sugerencia**. Nunca se aplica sola: con `needs_review: true` la respuesta sigue
   pendiente hasta que el docente confirme o venza el plazo (HU96).
2. **Cómo pasar la sugerencia a puntaje:** `correct: true` sugiere el puntaje completo del ítem;
   `false` sugiere 0. El docente puede poner cualquier otro valor.
3. `matched_terms`, `missing_terms`, `suspect_answer`, `reference_answer`, `grading_instructions`,
   `criteria`, `criteria_scores`, `justification`, `score` y el material **son solo para el docente**:
   nunca llegan a la vista del alumno ni se escriben en logs.
4. El texto devuelto se muestra como texto, nunca como HTML.
5. Un valor desconocido de `review_reason` o de `correction_path` se trata como "revisar": nunca rompe
   la cola ni se interpreta como correcto.
6. Tema 04 no llama a ningún proveedor de modelos ni reimplementa esta corrección.
7. **Aviso de revisión pendiente (L7.1, propuesta a confirmar con Tema 04):** con
   `needs_review: true`, la vista del alumno muestra, como texto y sin depender del color:

   > Tu respuesta está pendiente de revisión del profesor.

   El alumno nunca ve la sugerencia (regla 3), así que el aviso no la menciona. Es el mismo para
   cualquier `review_reason` y `correction_path`: no dice si el curso usa IA, si la bolsa se agotó ni
   cuánto saldo queda.
8. **Una falla técnica nunca es una nota:** una sugerencia con `ai_outcome: UNAVAILABLE`, desconocido
   o ausente nunca se asienta sin el docente, aunque `correct` sea `false`.
9. **Cómo pasar `score` a puntaje:** `score` por el puntaje del ítem sugiere el puntaje parcial. Sin
   `score`, vale la regla 2. El docente puede poner cualquier otro valor. Con criterios la regla es la
   misma: `score` ya es el total ponderado, y Tema 04 no recalcula nada con `criteria_scores`.
10. **Criterios de la pregunta (desde la 4.36.0):** Tema 04 valida `criteria` con las mismas reglas de
    la sección 4.2 al guardar la pregunta, y manda los de la versión que vio el alumno. Una rúbrica
    guardada en la biblioteca de Tema 04 se copia a la pregunta al elegirla; Tema 07 solo recibe los
    criterios copiados. Tema 04 limita los pesos a 2 decimales (CI-69) y exige `grading_instructions`
    con `rubric_ref`; `saved_rubric_ref` y `saved_criterion_ref` quedan en Tema 04 y no se mandan.

---

## 8. Compatibilidad y evolución

- **No rompe (Tema 07 lo puede hacer avisando por este archivo):**
  - agregar campos opcionales a la respuesta;
  - agregar valores a `review_reason` o a `correction_path`;
  - agregar campos opcionales al pedido.
- **Rompe (se acuerda con Tema 04 antes de mergear):** renombrar o quitar un campo, cambiar el
  significado de `correct` o de `needs_review`, cambiar la ruta, los status o los códigos `error`.
- **Lo que suma LLM-EP12-H02 (camino con IA), sin romper:**
  - `correction_path: AI` cuando el curso está en modo `AI_ENABLED`;
  - `needs_review` puede ser `false` solo cuando el modelo juez tiene confianza alta
    (`JUDGED_CONFIDENT`); la similitud sugiere, pero el docente confirma (sección 4.3);
  - cuatro valores nuevos de `review_reason`. Por ahora no viaja la confianza ni una justificación
    del juez.
  En un curso `NO_AI` o sin dato de modo, la respuesta es la de esta versión. Si el proveedor falla,
  también: queda el resultado sin IA, con `needs_review: true`.
- **Bolsa del curso agotada (L7), sin campos nuevos:** en un curso `AI_ENABLED` cuya bolsa de IA
  ya se gastó, la respuesta sale por el camino sin IA (`correction_path: NO_AI`, `needs_review:
  true`) sin llamar a ningún modelo. Para Tema 04 es indistinguible de un curso sin IA, a propósito:
  el aviso no revela saldos (regla 7 de la sección 7). El corte tiene su propio interruptor de Tema 07
  (`llm.open-answer.ai.course-budget.enabled`), apagado por defecto.
- **Respuesta sospechosa en el camino con IA:** una respuesta con `suspect_answer: true` **no se
  manda al modelo**. Se queda con el resultado sin IA y `needs_review: true`, sin gastar tokens ni
  exponer al juez.
- **Lo que suma la 4.15.0 (camino con rúbrica, acuerdo del 2026-10-23), sin romper:**
  - en el pedido, `grading_instructions` y `rubric_ref`, opcionales;
  - en la respuesta, `ai_outcome`, `score`, `justification`, `prompt_version` y `model`;
  - `RUBRIC_MET` y `RUBRIC_NOT_MET` en `review_reason`;
  - `needs_review` vuelve a ser siempre `true`: el juez con confianza alta ya no saca respuestas de la
    revisión.
- **Cambio de la regla de L7:** desde la 4.15.0, la bolsa agotada ya **no** es indistinguible para Tema
  04 de un curso sin IA: sale `ai_outcome: UNAVAILABLE`, mientras que un curso sin IA sale
  `NOT_APPLIED`. Sigue sin decir el motivo ni el saldo, y el alumno no ve nada de esto (regla 7 de la
  sección 7).
- **Cambio de idempotencia:** una respuesta `UNAVAILABLE` no se guarda bajo la clave (sección 4.5).
- **Lo que suma la 4.18.0, sin romper:** la ruta del catálogo de rúbricas predefinidas (sección 4.7).
  La corrección no cambia.
- **Lo que suma la 4.21.0, sin romper:** el asistente de rúbricas (sección 4.8). La corrección no cambia.
- **Lo que suma la 4.32.0, sin romper:** `organization_id` en la query (sección 4.1). Ya se aceptaba;
  ahora está declarado para comparar con la organización autenticada.
- **Cambio de la 4.33.0 (pedido por Tema 04):** una caída de Cursos al verificar una cohorte no
  registrada responde `503` con `Retry-After` en lugar del `404` uniforme (sección 6). Cambia un
  status, así que entra en "rompe" de esta sección; lo pide Tema 04, que ya trata los 5xx como
  pasajeros. El `404` para otra organización no cambia.
- **Lo que suma la 4.36.0 (criterios con peso, 2026-10-31), sin romper:** `criteria` en el pedido y
  `criteria_scores` en la respuesta, ambos opcionales. Un pedido sin `criteria` se corrige igual que
  antes (`open-answer-rubric-v1`). `correct` sigue siendo una sugerencia; con criterios lo decide el
  total ponderado (sección 4.3).
- **Lo que suma la 4.71.0 (re-análisis, 2026-11-10), sin romper:** `teacher_context` en el pedido,
  opcional. Un pedido sin el campo tiene el mismo prompt, el mismo `prompt_version` y la misma huella de
  idempotencia que antes, así un reintento de un pedido viejo no cambia de resultado.

---

## 9. Entornos

- La operación está **apagada por defecto** y se enciende con un interruptor de configuración de
  Tema 07. Apagada, responde `404`.
- Desarrollo local: con el perfil del laboratorio de Tema 07 y el material de demo del generador.
- El camino sin IA no consume tokens ni embeddings, así que no gasta bolsa ni cupo.
- El camino con IA tiene su propio interruptor (`llm.open-answer.ai.enabled`, apagado). Desde la
  4.15.0 usa el modelo de la función **`OPEN_ANSWER_GRADER`**, todo por el AI Gateway y siempre con la
  key del sistema:
  - lo asigna un **ADMIN**, por curso o global, con los endpoints de modelos por curso (ADR-027); el
    docente lo ve, pero no lo cambia;
  - sin asignación del curso rige la global, y sin global, el modelo de `evaluator`, como antes;
  - cambiar el modelo del corrector no recalibra el evaluador del tutor.

  La validación del camino con rúbrica es la de H02 · T2 redefinida, con un set sintético: no hay
  respuestas corregidas a mano por la cátedra.
- **Cuota propia del corrector (LLM-EP12-H02 · T5 y #240):** todo el camino con IA (el embedding de
  la búsqueda por enunciado y la evaluación con la rúbrica) gasta de un presupuesto diario propio del
  AI Gateway (`OPEN_ANSWER_GRADER`), separado del evaluador y del RAG. Agotado, el corrector cae al
  resultado sin IA con `ai_outcome: UNAVAILABLE` y `needs_review: true`, igual que ante una caída del
  proveedor, y ni el evaluador ni el RAG se enteran. El costo real se mide en las pruebas de
  integración (D4 del registro del 2026-10-23). Variables de Tema 07:

  | Variable | Por defecto | Qué fija |
  |---|---|---|
  | `LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_CALLS` | `6000` | Llamadas del corrector por día (UTC): con la rúbrica, hasta 2 por corrección (embedding de la búsqueda y evaluación), unas 3000 correcciones |
  | `LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_COST_USD` | `5` | Costo del corrector por día (UTC), en USD |
- **Plazo del camino con IA (LLM-EP12-H02):** la búsqueda del material y la evaluación con la rúbrica
  comparten un plazo total. Si queda menos que el mínimo para llamar al modelo, no se lo llama: la
  respuesta sale sin IA con `ai_outcome: UNAVAILABLE`. Con un plazo de 25 s o más, Tema 07 no arranca.
  Variables de Tema 07 (los nombres de las variables no cambian):

  | Variable | Por defecto | Qué fija |
  |---|---|---|
  | `LLM_OPEN_ANSWER_AI_DEADLINE` | `15s` | Plazo de todo el camino con IA; menor que 25 s |
  | `LLM_OPEN_ANSWER_AI_JUDGE_MIN_TIME` | `2s` | Tiempo mínimo (positivo) que tiene que quedar para llamar al juez |
  | `LLM_OPEN_ANSWER_AI_TIMEOUT` | `8s` | Tope de cada intento; no mayor que el plazo, que manda sobre el total (antes 20 s) |

---

## 10. Puntos abiertos

| # | Punto | Dueño |
|---|---|---|
| A1 | **De dónde saca Tema 04 el `course_cohort_id`** de la evaluación: hoy no lo guarda (el contenido solo tiene `challengeId`) | Tema 04 |
| A2 | Valores por defecto de `accept_coverage`, `reject_coverage` y `max_edit_distance` por curso. Se fijan en la implementación con ejemplos reales | Tema 07 |
| A3 | Alta del scope `llm.open-answer.grade` con Identidad para la plataforma real | Tema 07 con Tema 01 |
| A4 | **Texto del aviso de revisión pendiente** (regla 7 de la sección 7) y si la vista del alumno lo muestra a partir de `needs_review` (sí/no). L7.1 | Tema 04 con Tema 07 |

**Cerrados:**

- **Respuesta con intento de inyección:** no se rechaza; se marca con `suspect_answer` (sección 4.6).
- **Idempotencia:** se guarda la respuesta en el registro compartido, sin migración (sección 4.5).
- **A5, camino con rúbrica sin material (2026-10-23):** corre igual, con el enunciado y la rúbrica del
  docente (o la predefinida). El material, si lo hay, es contexto.
- **Motivos del camino con rúbrica (2026-10-23):** `RUBRIC_MET` y `RUBRIC_NOT_MET` (sección 4.3).
- **A6, listado de rúbricas predefinidas (2026-10-24):** `GET /api/llm/v1/open-answer-rubrics`, que llama
  el editor de preguntas del docente por el Gateway (sección 4.7).
- **A6, asistente de rúbricas (2026-10-24):** `POST /api/llm/v1/courses/{course_cohort_id}/open-answer-rubric-suggestions`,
  sincrónico y sin migración, que llama el editor de preguntas del docente por el Gateway (sección 4.8).
