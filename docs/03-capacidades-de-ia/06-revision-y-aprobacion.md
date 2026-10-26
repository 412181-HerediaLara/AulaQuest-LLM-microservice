# Revisión y aprobación de preguntas teóricas generadas (EP-11 · H03)

> **Estado:** contrato y migración aprobados (2026-10-03). Historia ref 4616, tareas ref 4630 a 4636 y 5324.
> Código asociado: `GenerationDraftController`, `DraftReviewService`, `JdbcGenerationDraftStore`;
> tablas `generation_drafts`, `generation_draft_questions`, `generation_review_events` (migración V52).
> Esquemas publicados en `docs/contracts/llm-service.openapi.yaml`.

## Qué resuelve

Una vez que un pedido de generación alcanza el estado `READY`, el docente del curso-cohorte puede revisar
las preguntas teóricas generadas. En esta etapa, el docente:
1. Visualiza cada pregunta con su enunciado, respuesta esperada u opciones, dificultad, y el fragmento de
   texto fuente del material junto con su número de página.
2. Edita manualmente el enunciado y la respuesta de preguntas que requieran ajustes pedagógicos.
3. Descarta preguntas que no considere pertinentes.
4. Solicita la regeneración puntual de una pregunta mediante el modelo de IA (hasta un tope de 3
   regeneraciones por pregunta), conservando el mismo fragmento fuente.
5. Aprueba el conjunto de preguntas una vez revisadas todas las preguntas. Lo aprobado adquiere inmutabilidad;
   cualquier modificación posterior exige abrir una nueva versión del borrador.
6. Mantiene un registro de auditoría inmutable de todas las acciones de revisión realizadas, indicando el actor,
   acción, marcas temporales y trazabilidad.

## Endpoints

Todas las operaciones se atienden bajo el API Gateway, requiriendo el scope `llm.generator.manage`
(`LLM_GENERATOR_REQUIRED_SCOPE`), el servicio de confianza `admin-service` y un docente verificado
del curso-cohorte. Todas las solicitudes propagan `X-Request-Id` y `traceparent`.

Prefijo base:
`/api/llm/v1/courses/{courseCohortId}/generation-requests/{generationRequestId}/draft`

| Método y ruta | Propósito | Códigos de respuesta |
|---|---|---|
| `GET …/draft` (`?version=N` opcional) | Consulta el borrador (última versión por defecto o versión indicada) | `200`, `404`, `409` si el pedido no está `READY` |
| `PATCH …/draft/questions/{questionId}` | Edita el enunciado y respuesta de una pregunta puntual | `200`, `400` con `violations`, `404`, `409` si la versión está aprobada |
| `PUT …/draft/questions/{questionId}/review` | Cambia el estado de revisión (`APPROVED`, `DISCARDED`, `PENDING`) | `200`, `400`, `404`, `409` si la versión está aprobada |
| `POST …/draft/questions/{questionId}/regeneration` | Solicita regenerar una pregunta con el modelo de IA | `200`, `404`, `409` (`regeneration_limit_reached`), `429`, `503` |
| `POST …/draft/approval` | Aprueba el conjunto de preguntas revisadas | `200`, `404`, `409` (`pending_questions` o `retired_sources`) |
| `POST …/draft/versions` | Abre una nueva versión en revisión a partir de una aprobada | `201` (`Location`), `404`, `409` si ya hay una versión en revisión |

> **Nota sobre la publicación en el OpenAPI:** `OpenApiContractTest` exige que toda operación
> publicada tenga un controller detrás. Por eso estas seis rutas no entraron al contrato junto con
> este documento: cada ruta se publica en el mismo commit que su controller (cuatro con el de
> editar, descartar y regenerar, y dos con el de aprobar y versiones). El contrato descrito acá no
> cambia.

---

### 1. Consulta de borrador (`GET …/draft`)

Permite obtener el conjunto de preguntas generadas en una versión determinada o en la última disponible.

- Parámetro de query opcional: `version` (entero `>= 1`). Si se omite, retorna la última versión registrada.
- Si el pedido de generación (`generationRequestId`) no se encuentra en estado `READY`, responde `409 Conflict`.
- Estructura de respuesta `200 OK`:
  ```json
  {
    "generation_request_id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
    "version": 1,
    "status": "IN_REVIEW",
    "counts": {
      "pending": 8,
      "approved": 1,
      "discarded": 1
    },
    "created_at": "2026-10-03T10:15:00Z",
    "questions": [
      {
        "id": "11111111-2222-3333-4444-555555555555",
        "position": 1,
        "type": "MULTIPLE_CHOICE",
        "difficulty": "MEDIUM",
        "statement": "¿Cuál es la función principal de la clave primaria?",
        "options": ["Identificar de forma unívoca cada tupla", "Permitir valores nulos", "Ordenar el archivo físico", "Duplicar datos"],
        "correct_option_index": 0,
        "review_status": "PENDING",
        "edited": false,
        "regenerations_used": 0,
        "regenerations_left": 3,
        "generation_failed": false,
        "source": {
          "document_id": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
          "document_name": "Unidad 1 - Bases de Datos Relacionales.pdf",
          "page_number": 4,
          "text": "La clave primaria asegura la unicidad e integridad de cada tupla dentro de la relación."
        }
      }
    ]
  }
  ```

---

### 2. Edición de pregunta (`PATCH …/draft/questions/{questionId}`)

Permite modificar manualmente el enunciado y la respuesta de una pregunta.

- **Campos inmutables:** `type`, `difficulty`, `position` y `source` (fragmento fuente y página) no pueden modificarse;
  deben mantenerse idénticos para garantizar la cobertura del plan pedagógico original.
- **Validación:** Se valida sintaxis y esquema de la respuesta según el tipo (D12). En caso de error, responde `400 Bad Request`
  con el detalle en `violations`.
- **Efecto colateral:** Si la pregunta se encontraba en estado `APPROVED` o `DISCARDED`, al editarse retorna automáticamente a `PENDING` (D13).
- Si la versión del borrador ya fue aprobada (`APPROVED`), responde `409 Conflict` con error `draft_not_editable` (D14).

Cuerpo de ejemplo:
```json
{
  "statement": "¿Qué propiedad define inequívocamente a una clave primaria en el modelo relacional?",
  "options": [
    "Identificar de forma unívoca cada tupla sin admitir nulos",
    "Permitir valores duplicados",
    "Garantizar orden físico",
    "Almacenar tipos BLOB"
  ],
  "correct_option_index": 0
}
```

---

### 3. Revisión individual (`PUT …/draft/questions/{questionId}/review`)

Establece el veredicto del docente sobre una pregunta específica.

- Valores posibles de `review_status`: `APPROVED`, `DISCARDED`, `PENDING`.
- **Preguntas fallidas:** Una pregunta cuyo estado de generación fue fallido (`generation_failed: true`) solo puede
  marcarse como `DISCARDED` o ser regenerada; si se intenta marcar `APPROVED`, se rechaza con `400 Bad Request` (D8).
- Si la versión del borrador está aprobada, responde `409 Conflict`.

Cuerpo:
```json
{
  "review_status": "APPROVED"
}
```

---

### 4. Regeneración de pregunta (`POST …/draft/questions/{questionId}/regeneration`)

Invoca al modelo de lenguaje para volver a generar una pregunta puntual.

- **Mismo fragmento:** La regeneración utiliza exactamente el mismo fragmento fuente (`source`) de la pregunta para
  preservar la cobertura temática (D6).
- **Mismo contexto del pedido:** La regeneración reutiliza el tema de foco (`focus_topic`) y las
  indicaciones (`instructions`) del pedido original, de modo que una indicación como "sin código" se
  mantiene en la pregunta regenerada.
- **Espera sincrónica:** La llamada espera la respuesta del modelo respetando el timeout del gateway (D5).
- **Tope de intentos:** Cada pregunta dispone de hasta 3 regeneraciones (`regenerations_used` entre 0 y 3).
  Al intentar una cuarta regeneración, responde `409 Conflict` con error `regeneration_limit_reached` y `limit: 3` (D16).
- **Consumo ante fallas:** Si una regeneración no supera las validaciones automáticas tras sus reintentos internos,
  igualmente consume uno de los 3 intentos y la pregunta permanece con el contenido anterior (D7).
- Errores de capacidad o proveedor:
  - `429 Too Many Requests`: Si se agota la cuota asignada a la función `generator`.
  - `503 Service Unavailable`: Si el proveedor del modelo no responde. La pregunta previa no se altera.

---

### 5. Aprobación del conjunto (`POST …/draft/approval`)

Consolida el conjunto de preguntas y finaliza la revisión de la versión.

- **Completitud obligatoria:** No puede haber preguntas en estado `PENDING` (D9). Si existen pendientes, responde
  `409 Conflict` con error `pending_questions` y la lista de UUIDs en `pending_question_ids`.
- **Al menos una aprobada:** Debe haber como mínimo una pregunta en estado `APPROVED` (D10). Si todas están
  descartadas, se rechaza la aprobación.
- **Fuentes retiradas:** Si algún documento fuente fue dado de baja en el curso-cohorte, responde `409 Conflict`
  con error `retired_sources` y los UUIDs en `affected_question_ids`. El docente puede forzar la aprobación
  enviando `acknowledge_retired_sources: true` en el cuerpo (D11).
- **Inmutabilidad:** Al aprobarse, la versión pasa a estado `APPROVED`, se registra `approved_by` (UUID del docente),
  `approved_at` (marca temporal actual) y los totales `approved_count` y `discarded_count`.

Cuerpo opcional:
```json
{
  "acknowledge_retired_sources": true
}
```

---

### 6. Creación de nueva versión (`POST …/draft/versions`)

Permite reabrir la revisión creando una nueva versión a partir de una versión aprobada (D14).

- **Condición:** La última versión existente debe estar en estado `APPROVED`. Si ya existe una versión `IN_REVIEW`,
  responde `409 Conflict`.
- **Herencia de preguntas:** La nueva versión copia todas las preguntas conservando su estado de revisión
  (`APPROVED` o `DISCARDED`) y su contador de regeneraciones consumidas (`regenerations_used`) (D15).
- Responde `201 Created` con la cabecera `Location` apuntando a la nueva versión (`…/draft?version=N+1`).

---

## Decisiones de arquitectura y dominio (D1 a D18)

| Decisión | Criterio aplicado |
|---|---|
| **D1 · Autorización** | Cualquier docente perteneciente al curso-cohorte puede revisar el borrador, no únicamente quien originó el pedido. |
| **D5 · Regeneración** | La regeneración de una pregunta es sincrónica y espera la respuesta del modelo bajo el gateway. |
| **D6 · Fragmento de regeneración** | Se reutiliza el mismo fragmento fuente original para conservar la cobertura temática. |
| **D7 · Consumo de regeneración** | Si el modelo genera contenido inválido, se contabiliza el intento y la pregunta previa no se altera. |
| **D8 · Preguntas fallidas** | Preguntas con `generation_failed: true` solo pueden regenerarse o descartarse; no pueden aprobarse. |
| **D9 · Completitud de revisión** | Cada pregunta debe marcarse explícitamente como `APPROVED` o `DISCARDED`. |
| **D10 · Mínimo de aprobadas** | No se permite aprobar un borrador con 100% de preguntas descartadas. |
| **D11 · Fuentes retiradas** | El retiro de un documento genera `409 Conflict`, subsanable con `acknowledge_retired_sources: true`. |
| **D12 · Validación de edición** | La edición manual valida el esquema estructural y tipos del payload, sin contrastar el texto contra el fragmento. |
| **D13 · Vuelta a PENDING** | Editar una pregunta aprobada o descartada la regresa a estado `PENDING`. |
| **D14 · Versiones explícitas** | Las versiones aprobadas son inmutables. Modificaciones posteriores requieren crear una nueva versión (`POST …/versions`). |
| **D15 · Estado en nueva versión** | La nueva versión hereda el estado de cada pregunta y el contador acumulado de regeneraciones. |
| **D16 · Código de tope** | Alcanzar el límite de 3 regeneraciones retorna `409 Conflict` con `error: "regeneration_limit_reached"`. |
| **D17 · Métricas y conteos** | Se almacenan conteos en la base de datos y se incrementan métricas en Micrometer. |
| **D18 · Material en pruebas y demo** | La demo y pruebas utilizan material en memoria simulado hasta la disponibilidad del adaptador RAG definitivo. |

---

## Demo local

La primera entrega de esta historia es una demo local con una página de prueba, como las del tutor y
del evaluador. El recorrido completo está en
[`../registro/2026-10-03-generador-revision-y-aprobacion.md`](../registro/2026-10-03-generador-revision-y-aprobacion.md).

```bash
scripts/up.sh local generador-demo   # abre http://localhost:8092
scripts/down.sh local generador-demo
```

La página ([`labs/html/generador-demo/index.html`](../../labs/html/generador-demo/index.html)) usa el borde con
identidad inyectada de [`labs/html/generador-demo/default.conf.template`](../../labs/html/generador-demo/default.conf.template)
y el compose [`compose.generador-demo.yaml`](../../compose.generador-demo.yaml). Muestra: asignar el
modelo `fake-generator` a la función `generator`, pedir una evaluación teórica (y un pedido inválido,
`400`), seguir el estado hasta `READY`, cargar el borrador, editar, descartar, regenerar (con el tope
de 3 en `409 regeneration_limit_reached`), aprobar el conjunto, abrir una versión nueva y releer una
versión anterior. El material del curso se carga en memoria desde `labs/html/generador-demo/material.json`
y el modelo de la demo es `fake-generator`: recorre el AI Gateway real sin gastar tokens.

### Evidencia ejecutada

El coordinador levantó el stack con `scripts/up.sh local generador-demo -- -d` y recorrió el flujo
completo **por HTTP** a través del nginx de la demo (`127.0.0.1:8092`), con las mismas llamadas que
hace la página, y después lo bajó con `scripts/down.sh local generador-demo`. El resultado paso a paso
(estado, borrador, edición, descarte, las tres regeneraciones y el `409` de la cuarta, aprobación,
`409 draft_not_editable` sobre lo aprobado y versión nueva) está en el registro
[`2026-10-03-generador-revision-y-aprobacion.md`](../registro/2026-10-03-generador-revision-y-aprobacion.md).
El recorrido **visual en el navegador** todavía no se ejecutó (la extensión de Chrome no estaba
conectada); lo verificado es el flujo HTTP.

---

## Seguridad y privacidad

- **Respuesta unificada ante no autorizados (T6):** Docentes de otros cursos, alumnos o pedidos inexistentes devuelven
  el mismo código `404 Not Found` con el mismo `ProblemDetail`, impidiendo la inferencia de existencia de borradores ajenos.
- **Filtro obligatorio:** Toda consulta en la persistencia filtra de forma estricta por `course_cohort_id`.
- **Privacidad en auditoría:** La tabla `generation_review_events` registra los cambios estructurales (`before_state` y `after_state`),
  pero nunca almacena los prompts del sistema ni las indicaciones docentes en texto plano.
