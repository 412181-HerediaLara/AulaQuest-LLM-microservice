# Pedido de generación de una evaluación y su estado (EP-11 · H01)

> **Estado:** implementado para la demo local (aprobado por el usuario el 2026-10-02; el equipo y el
> frontend compartido lo confirman después de la demo, no frena la demo). Tarea ref 4608, historia ref 4607.
> Código: `GenerationRequestController`, `GenerationRequestService`, `GenerationJobRunner` y
> `JdbcGenerationRequestStore`; tabla `generation_requests` (migración V50).
> Publicado en `docs/contracts/llm-service.openapi.yaml` (tarea ref 4614), con un ejemplo de cada respuesta.

## Qué es real y qué es simulado (primera entrega)

Decisión del 2026-10-02: la primera entrega prueba el pedido, el estado y el trabajo con piezas
simuladas, para no esperar a otros equipos ni a otras historias. **Nada de lo simulado habla con un
proveedor de modelos ni con el RAG real.** Con el productor simulado (el valor por defecto), que
`READY` aparezca no significa que haya preguntas generadas; con el real, el pedido `READY` tiene su
borrador.

| Pieza | Hoy | Cuándo pasa a lo real |
|---|---|---|
| Contenido generado | Conviven por `llm.generator.jobs.producer`: `SimulatedDraftProducer` (`simulated`, por defecto; no llama al modelo ni guarda preguntas) y el real `QuestionDraftProducer` (`real`; usa `QuestionGenerationService` y el AI Gateway y guarda el borrador versión 1) y el modo prueba `demo`, que reutiliza ese mismo flujo pero solo con el proveedor `fake` (ver «Modo prueba») | Ya está: la H03 trajo el productor real y la migración de borradores (tarea ref 4631) |
| Material del curso (documentos y páginas) | `GeneratorMaterialPort` con `InMemoryGeneratorMaterialAdapter` (documentos de ejemplo cargados a mano); en las pruebas, `SampleCourseMaterial`; la demo lo carga de `labs/html/generador-demo/material.json` | Historia ref 5362: adaptador de solo lectura sobre `rag_documents` y `rag_chunks` |
| Modelo que genera | En la demo, el modelo `fake-generator` de `provider-fake`, que recorre el AI Gateway real | El modelo real que se asigne a la función `generator` con `PUT /api/llm/model-assignments/generator` |
| Servicio de cursos (¿es docente del curso?) | En las pruebas de integración, un stub HTTP; en la demo local, el `courses-mock` del laboratorio | El servicio de cursos real por el API Gateway (no cambia el código: ya usa `CourseAuthorization`) |
| Identidad del docente | Headers que el Gateway inyecta; en el laboratorio los inyecta nginx | Gateway real, que debe enviar el scope `llm.generator.manage` |
| Cupo diario | Valor estándar de prueba (3 por día) | Cupo según el plan del docente |

Lo que sí es real y está probado contra PostgreSQL: la validación del pedido, la idempotencia, la
tabla `generation_requests`, la cola con `SKIP LOCKED`, los reintentos, el cupo diario y los estados.

## Cómo se enciende

Todo lo de esta página (endpoints, trabajo y cola) existe solo con `llm.generator.jobs.enabled=true`
(`LLM_GENERATOR_JOBS_ENABLED`); apagado por defecto, porque sin el generador real un pedido aceptado
quedaría pendiente para siempre. Encendido exige un bean `GeneratorMaterialPort`: el RAG real con
`LLM_GENERATOR_MATERIAL_SOURCE=rag` (historia ref 5362, solo lectura sobre `rag_documents` y `rag_chunks`)
o el material en memoria de la demo; sin uno de los dos la aplicación no arranca.
El material de la demo se carga del archivo de `LLM_GENERATOR_DEMO_MATERIAL_PATH` y solo lo ve la cohorte
que el archivo declara. Con `LLM_GENERATOR_DEMO_MATERIAL_ALL_COHORTS=true` (apagado por defecto) lo ve
cualquier cohorte; es solo para pruebas de integración y deja un `WARN` al arrancar.

**Quién puede llamar.** El docente que llega al Gateway como usuario (`X-Principal-Type: user`, `X-User-Id`
y un rol docente como `PROFESSOR`). Un usuario autenticado sin rol docente (alumno, gestor, solo lectura)
recibe `403`; sin identidad, `401`.
Sigue valiendo la llamada de servicio: `X-Service-Id: admin-service` (`LLM_GENERATOR_TRUSTED_SERVICE`) con el
scope `llm.generator.manage` (`LLM_GENERATOR_REQUIRED_SCOPE`) y el usuario delegado.

**Solo el rol `PROFESSOR`** opera el generador: `TEACHER`, `DOCENTE`, `PROFESSOR_READ_ONLY`, gestor y
alumno reciben `403`. Además, con `llm.generator.require-membership=true` (por defecto) debe ser docente
activo de la cohorte según el servicio de cursos; un docente ajeno, un curso ajeno y uno inexistente reciben
el mismo `403`. La llamada de servicio valida siempre a su docente delegado contra cursos.

**Excepción transitoria (decisión de producto del 2026-10-11):** con `LLM_GENERATOR_REQUIRE_MEMBERSHIP=false`
el usuario con rol `PROFESSOR` no se consulta contra cursos y puede operar sobre cualquier cohorte. Es solo
para el server mientras el token de servicio contra cursos no sea válido (historia 8091); se vuelve a `true`
cuando Identity dé el alta del cliente. La regla es solo del generador
(`CourseAuthorization.requireGenerationTeacher`): el resto de `llm-service` sigue con `requireCourseTeacher` (lectura) y `requireCourseMutation` (escritura).

**Límite de la excepción:** el productor real (`LLM_GENERATOR_JOBS_PRODUCER=real`, el que gasta modelo) **no
arranca** con `LLM_GENERATOR_REQUIRE_MEMBERSHIP=false`: el contexto falla al iniciar con un mensaje que lo
explica (`RealProducerMembershipGuardConfiguration`). Sin el control por cohorte, cualquier `PROFESSOR`
consumiría modelo sobre cualquier cohorte. Con la excepción vigente corre el productor simulado o el `demo`
(que no gasta modelo); para generar con modelo real hay que volver antes a `true`.

## Modo prueba (productor `demo`)

Sirve para que un equipo consumidor (Tema 04) pruebe la conexión real con `llm-service` por el Gateway sin
RAG cargado ni modelo real. Se enciende con `LLM_GENERATOR_JOBS_PRODUCER=demo`.

- **Qué hace:** reutiliza `QuestionDraftProducer`, `QuestionGenerationService` y el AI Gateway. El material sale
  de un JSON en memoria (`LLM_GENERATOR_DEMO_MATERIAL_PATH`, el de `labs/html/generador-demo`) y el modelo es
  `fake-generator`, que arma cada pregunta desde su fragmento sin llamar a ningún proveedor.
- **Solo fake por diseño:** `FakeOnlyQuestionModel` rechaza cualquier proveedor que no sea `fake` en la
  función `generator`, antes de llamar al Gateway. Con `demo` el servicio siembra `fake-generator` en `generator`
  si no hay asignación y nunca pisa una existente.
- **Arranque:** exige material en memoria (y no `LLM_GENERATOR_MATERIAL_SOURCE=rag`), perfil `dev` o `test`
  y `LLM_PROVIDER_FAKE_ENABLED=true`; si falta algo, falla con un mensaje que lo explica. A diferencia de `real`,
  arranca con `LLM_GENERATOR_REQUIRE_MEMBERSHIP=false`, porque no consume modelo.
- **Qué ve Tema 04:** los tres documentos de prueba para cualquier cohorte
  (`LLM_GENERATOR_DEMO_MATERIAL_ALL_COHORTS=true`), pedido `202`, estado `READY`, borrador con preguntas, edición,
  dictamen, regeneración (hasta 3 por pregunta), aprobación y nueva versión.
- **Límites:** el contenido no es real ni pedagógico; rige el cupo diario del docente
  (`LLM_GENERATOR_JOBS_DAILY_QUOTA`); no se toca el RAG ni se gasta ningún modelo.
- **Cómo reportar un fallo:** con el `X-Request-Id` de la llamada que falló.
- **Cómo se pasa a lo real:** cargar el RAG y `LLM_GENERATOR_MATERIAL_SOURCE=rag`, quitar la ruta demo, volver
  a `LLM_GENERATOR_REQUIRE_MEMBERSHIP=true` (alta en Identity, historia 8091) y recién entonces
  `LLM_GENERATOR_JOBS_PRODUCER=real` con un modelo real asignado a `generator`.

## Con un modelo real (prueba del 2026-10-20)

Probado en local con `openai/gpt-oss-120b` en Groq y el material de la demo
([registro](../registro/2026-10-20-generador-prueba-modelo-real.md)):

- **Tope de tokens.** Los modelos que razonan gastan parte de la salida en el razonamiento. Con el tope de
  512 la pregunta llegaba vacía; el generador tiene su propio tope, `llm.generator.max-output-tokens`
  (`LLM_GENERATOR_MAX_OUTPUT_TOKENS`, 2048 en esa prueba; hoy 8192 por la propuesta asistida de casos), y con él no hubo respuestas vacías
  ([registro del tope](../registro/2026-10-20-generador-tope-tokens.md)).
- **Una falla aislada del proveedor tumbaba el pedido entero:** se reintentaba todo y se perdían las
  preguntas ya generadas. Corregido el 2026-10-21: esa pregunta queda marcada como `generation_failed` y el
  resto sigue ([registro](../registro/2026-10-21-generador-pregunta-fallida.md)).
- **Calidad.** Las preguntas salen del material. Verdadero/falso, palabra única y desarrollo resultaron
  correctas; en opción múltiple aparecieron preguntas con más de una opción correcta, distractores flojos y
  enunciados que nombran «el fragmento», que el alumno no ve. La revisión docente es necesaria.

Mejora pendiente, sin implementar: instrucciones de opción múltiple (distractores falsos y plausibles, sin
nombrar el fragmento).

## Qué resuelve

El docente pide una generación y sigue su estado sin esperar con la pantalla abierta. El pedido crea un
trabajo que se procesa aparte; la respuesta del pedido no espera a la generación.

## Endpoints

Todos bajo el API Gateway, con `X-Request-Id` y `traceparent`. El curso-cohorte sale de la ruta y se
autoriza contra el servicio de cursos; **no** viaja en el cuerpo.

| Método y ruta | Para qué |
|---|---|
| `POST /api/llm/v1/courses/{courseCohortId}/generation-requests` | Pedir una generación |
| `GET /api/llm/v1/courses/{courseCohortId}/generation-requests/{id}` | Consultar el estado de un pedido |
| `GET /api/llm/v1/courses/{courseCohortId}/generation-requests` | Listar los pedidos del docente (más nuevo primero) |

### Pedido

Header obligatorio `Idempotency-Key` (UUID). Cuerpo:

| Campo | Obligatorio | Reglas |
|---|---|---|
| `kind` | sí | `THEORY` o `PRACTICAL`. El generador real de cada uno llega con su historia; el simulado procesa ambos |
| `total_questions` | sí | de 1 al tope (`llm.generator.max-questions`, hoy 30) |
| `type_percent` | sí | porcentaje entero por `MULTIPLE_CHOICE`, `TRUE_FALSE`, `SHORT_ANSWER`, `OPEN_ANSWER`, `MATCHING`, `ORDERING`, `MISSING_WORD`, `NUMERIC`, `CLOZE`; suma 100. La clave se acepta en mayúscula o en snake_case (`multiple_choice`): el front compartido convierte todas las claves a snake_case. La misma clave en las dos formas se rechaza |
| `difficulty_percent` | sí | porcentaje entero por `EASY`, `MEDIUM`, `HARD`; suma 100. Un nivel único es 100 % en ese nivel |
| `documents` | sí | de 1 al tope (`max-documents`, hoy 5); cada uno `{document_id, page_from?, page_to?}`, sin repetir |
| `focus_topic` | no | hasta `max-focus-topic-chars` (hoy 200); solo orienta la preferencia |
| `instructions` | no | hasta `max-instructions-chars` (hoy 1000); se guarda y viaja como dato, nunca como instrucción |

Los documentos tienen que ser de la cohorte y seguir activos, y el rango de páginas tiene que existir en
el documento. Las indicaciones y el tema de foco no cambian la cantidad, los tipos ni la regla de que toda
pregunta sale del material.

```json
{
  "kind": "THEORY",
  "total_questions": 10,
  "type_percent": {"MULTIPLE_CHOICE": 60, "TRUE_FALSE": 20, "SHORT_ANSWER": 0, "OPEN_ANSWER": 20},
  "difficulty_percent": {"EASY": 0, "MEDIUM": 100, "HARD": 0},
  "documents": [{"document_id": "…", "page_from": 1, "page_to": 12}, {"document_id": "…"}],
  "focus_topic": "normalización",
  "instructions": "Preguntas cortas, sin código."
}
```

### Respuestas del pedido

| Caso | Respuesta |
|---|---|
| Aceptado | `202`, `Location` al pedido y `{id, status: "PENDING", …}` |
| Repetido (misma clave, mismo cuerpo) | `200` con el mismo `id`; no se crea otro trabajo |
| Misma clave con otro cuerpo | `422` `ProblemDetail`: la clave ya se usó con otro pedido |
| Pedido inválido | `400` `ProblemDetail` con la lista de violaciones; no se crea nada |
| Sin clave de idempotencia o clave no UUID | `400` `ProblemDetail` |
| Cupo diario agotado | `429` `ProblemDetail` (`error: quota_exceeded`, `function: generator`, `retryAfter`) y header `Retry-After` en segundos hasta la medianoche UTC; no se crea nada |
| El usuario no tiene rol `PROFESSOR`, o (con el control de membresía) no es docente del curso-cohorte, o el curso es de otro o no existe | `403`, la misma respuesta en los casos de curso; no se crea nada ni se consume cupo |
| Servicio de cursos caído | `503` |

### Estado de un pedido

```json
{
  "id": "…",
  "kind": "THEORY",
  "status": "PENDING",
  "total_questions": 10,
  "created_at": "2026-10-02T10:00:00Z",
  "attempts": 0
}
```

Los campos sin valor (`started_at`, `finished_at`, `failure_code`, `failure_detail`) no se envían. Un pedido
fallido trae además `failure_code` (`GENERATION_FAILED`, `INSUFFICIENT_MATERIAL`, `INVALID_REQUEST` o
`ATTEMPTS_EXHAUSTED`) y `failure_detail`. Un pedido que vuelve a `PENDING` para reintentarse conserva el
`failure_code` del último intento.

`status` es siempre uno de cuatro valores:

| Valor | Significa |
|---|---|
| `PENDING` | aceptado, esperando que un trabajo lo tome (también tras un fallo que aún tiene reintentos) |
| `GENERATING` | un trabajo lo está procesando |
| `READY` | terminó; el contenido lo entrega la historia de preguntas (H03) |
| `FAILED` | agotó los reintentos; `failure_code` y `failure_detail` dicen el motivo |

La respuesta no incluye datos de alumnos, el prompt ni el texto de las indicaciones libres. Un pedido de
otro curso-cohorte o inexistente responde `404`.

## Trabajo diferido

- Los pedidos pendientes los toma un trabajo con `SELECT … FOR UPDATE SKIP LOCKED`: dos trabajos
  concurrentes no toman el mismo pedido.
- Un trabajo que falla vuelve a `PENDING` con una espera creciente hasta agotar los reintentos; agotados,
  queda `FAILED` con el motivo. Un reintento no duplica el resultado.
- Un pedido en `GENERATING` que supera el tiempo máximo (el trabajo murió) se vuelve a tomar.
- El trabajo guarda `request_id` y `traceparent` del pedido y los usa al procesarlo.
- En la primera entrega el trabajo usa un generador simulado y está apagado por defecto
  (`llm.generator.jobs.enabled=false`); la demo lo enciende.

## Límites

Los topes de cantidad, documentos y largos ya existen (`04-esquema-preguntas-teoricas.md`). Nuevos
(`llm.generator.jobs.*`):

| Propiedad | Propuesto | Qué limita |
|---|---|---|
| `llm.generator.jobs.max-attempts` | 3 | intentos por pedido antes de quedar `FAILED` |
| `llm.generator.jobs.retry-delay` | 30 s (se duplica por intento) | espera antes de reintentar |
| `llm.generator.jobs.max-running` | 10 min | tiempo máximo de un trabajo antes de volver a tomarlo |
| `llm.generator.jobs.poll-delay-ms` | 2000 | cada cuánto busca pedidos |
| `llm.generator.jobs.simulated-delay` | 0 s | demora del generador simulado, para ver `GENERATING` en la demo |
| `llm.generator.jobs.daily-quota` | 3 | pedidos por día UTC de un docente en un curso-cohorte |

El cupo es un valor estándar de prueba: más adelante dependerá del plan del docente. Cuentan todos los
pedidos aceptados del día, cualquiera sea su estado. No consumen cupo los pedidos rechazados, los
repetidos (misma clave y mismo cuerpo) ni las consultas. Para probar o hacer una demo con más pedidos se
sube con `LLM_GENERATOR_JOBS_DAILY_QUOTA`. Es independiente del tope global de la función `generator`
del AI Gateway.

## Fuera de esta entrega

El contenido de las preguntas (H03), el cupo según el plan del docente, la actualización de la entrada
`llm-service-http-contract` de skillhub (después del merge) y la pantalla (frontend compartido).
