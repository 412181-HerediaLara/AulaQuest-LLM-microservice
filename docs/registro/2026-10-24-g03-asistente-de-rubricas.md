# G03 — Asistente de rúbricas del corrector

Fecha del registro: 2026-10-24. Épica G03 "Corrector de preguntas abiertas teóricas" (Taiga ref 7726),
LLM-EP12-H02 (ref 7730), paso L5 del plan del
[registro del 2026-10-23](2026-10-23-g03-corrector-con-rubrica-del-docente.md).

## Decisión anterior

- La cátedra pide que el sistema ofrezca asistencia a pedido para configurar la evaluación, sin bloquear
  nunca al docente.
- La propuesta del 23/10 planteaba el asistente como un trabajo asíncrono del copiloto, y el punto A6 del
  contrato dejaba abiertos la ruta y quién la llama.
- El catálogo de rúbricas predefinidas (L4,
  [registro](2026-10-24-g03-rubricas-predefinidas.md)) ya cerró la mitad de A6.

## Qué cambia

`POST /api/llm/v1/courses/{courseCohortId}/open-answer-rubric-suggestions` sugiere una rúbrica para una
pregunta abierta. Lo llama **el editor de preguntas del docente**, por el API Gateway, igual que el
catálogo:

1. El docente escribe el enunciado y, si quiere, su rúbrica actual y la respuesta modelo.
2. Pide una sugerencia; el asistente responde la rúbrica y una explicación corta.
3. Si la acepta, el front copia el texto a `criterion.grading_instructions` y el docente lo edita.

Solo sugiere: LLM no guarda nada y la sugerencia no lleva `rubric_ref`, porque no sale del catálogo.

## Por qué sincrónico

Se eligió la versión más simple de las dos que se evaluaron:

| | Asíncrona (propuesta del 23/10) | **Sincrónica (elegida)** |
|---|---|---|
| Rutas | `POST` (`202`) y `GET` para consultar | Un solo `POST` |
| Migración | Sí: ampliar el `CHECK` de tipos de `authoring_jobs` (V171) | **No** |
| Código | Tipo de trabajo, worker, estados y `GET` | Servicio, prompt y controlador |
| Front | Encolar y consultar | Una llamada con un "cargando…" |

El corrector ya llama a un modelo dentro del pedido con un plazo total menor que los 25 s del Gateway, y
el asistente reusa ese mecanismo. Si el modelo tarda más, responde `503` y el docente reintenta o escribe
la rúbrica; para un texto corto eso debería pasar poco.

## Reglas

| Tema | Regla | Por qué |
|---|---|---|
| Quién la pide | Un docente del curso con permiso de edición (`requireCourseMutation`), o un ADMIN | Gasta IA del curso; un docente de solo lectura no |
| Qué recibe | `question_statement` (obligatorio, 2000), `grading_instructions` (4000) y `reference_answer` (2000), con los topes del corrector | Los mismos textos que después viajan en la corrección |
| Qué nunca recibe | Respuestas de alumnos | Es configuración del docente |
| Qué devuelve | `grading_instructions` (hasta 4000), `rationale` (hasta 1000), `model` y `prompt_version` | El texto entra en el `criterion`; la explicación y la trazabilidad son para el docente |
| Modelo y cuota | Función `generator`, dominio `generator` | Es autoría, como el asistente del evaluador del tutor; no le quita cuota a la corrección de los alumnos |
| Plazo | `llm.open-answer.ai.deadline` (15 s) en total y `llm.open-answer.ai.timeout` (8 s) por intento, sin reintentos propios del proveedor | Los del corrector: ya están validados contra el corte del Gateway |
| Sin IA | Curso sin IA, modo sin confirmar o `llm.open-answer.ai.enabled=false`: `409 ai_disabled`, sin llamar a nadie. Con el camino apagado el detalle es neutro y no nombra al curso | Nunca bloquea: el docente escribe la rúbrica o elige una predefinida |
| Cuota agotada | `429 budget_exceeded` | El mismo error que el resto de las rutas con IA |
| Falla del modelo | `503`, sin decir el motivo (plazo, formato, modelo sin asignar) | El docente puede reintentar |
| Textos del docente | Viajan como dato, delimitados y con las etiquetas neutralizadas | Ningún texto puede cambiar las reglas del asistente |
| Interruptor | Apagada salvo `llm.open-answer.enabled=true` (`404`) | Como el resto del corrector |

## Implementación

- **Dominio:** `RubricSuggestion` exige una rúbrica que entre en `grading_instructions` y una explicación
  acotada.
- **Aplicación:** `RubricSuggestionService` valida el pedido, corre la llamada dentro de `AiCallScope`
  (dominio `generator`, curso y docente) con el plazo del camino con IA, y traduce las fallas: `409` y
  `429` pasan tal cual, el resto es `503` sin detalles. Con el camino con IA apagado lanza
  `RubricAssistantDisabledException`: el mismo `409 ai_disabled`, pero con un detalle neutro y sin
  `course_cohort_id`, porque el curso sí puede usar IA. El puerto es `OpenAnswerRubricSuggesterPort`.
- **Adaptador:** `GatewayRubricSuggester`, con el prompt `open-answer-rubric-suggestion-v1`. Resuelve el
  modelo de `generator` del curso (o el global) y pasa por el `GatewayExecutor`, que aplica la guarda de
  curso sin IA y la cuota. Solo existe con el camino con IA encendido (`OpenAnswerAiConfiguration`).
- **Ruta:** `OpenAnswerRubricSuggestionController`, con `@OpenAnswerCorrectionEnabled`.
- **Proveedor fake:** responde una rúbrica fija cuando el prompt es el del asistente, con los dos modelos
  fake de `generator`.

## Contratos

Sin migración ni dependencias nuevas.

- OpenAPI **4.21.0**, aditivo: la ruta y los esquemas `OpenAnswerRubricSuggestionRequest` y
  `OpenAnswerRubricSuggestion`. El `409`, el `429` y el `503` declaran `application/problem+json` con
  `OpenAnswerProblem`, como el `400`.
- Contrato narrativo con Tema 04: sección 4.8 nueva y sección 8. **A6 queda cerrado.**

## Pendiente

- **Material del RAG:** la sugerencia no usa todavía el material del curso. Se puede sumar después sin
  romper el contrato.
- **Front:** el editor de preguntas tiene que llamar a esta ruta, al final del plan.

## Evidencia

Pruebas focalizadas, 0 fallas:

- `RubricSuggestionTest` (7): textos obligatorios, topes de 4000 y 1000, modelo y versión obligatorios.
- `GatewayRubricSuggesterTest` (20): modelo de `generator` del curso; enunciado, rúbrica y respuesta
  modelo etiquetados y neutralizados; textos largos recortados; JSON en bloque de código; explicación
  larga recortada; formatos inválidos rechazados; asignación ausente, deshabilitada o huérfana; cuota de
  `generator` y no la del corrector; cuota agotada sin llamar al modelo; el proveedor recibe solo el
  tiempo del intento y sin reintentos propios.
- `RubricSuggestionServiceTest` (5): ámbito `generator` con curso y docente y el plazo completo; `400`
  con cada motivo y sin llamar al modelo; camino con IA apagado; `409` y `429` pasan tal cual; cualquier
  otra falla es `503` sin detalles.
- `OpenAnswerRubricSuggestionControllerTest` (9): `200` en `snake_case`; solo el enunciado es
  obligatorio; `400` sin repetir los textos; JSON roto; `403` sin permiso de edición antes de llamar al
  modelo; `401`; `409`, `429` y `503` sin detalles.
- `FakeAiProviderAdapterTest`: la rúbrica fija con los dos modelos de `generator`.
- `OpenAnswerRubricSuggestionIT` (PostgreSQL real, seguridad y membresía reales, proveedor fake por el
  AI Gateway):
  - un docente del curso recibe la rúbrica y la llamada queda registrada en `generator`;
  - un curso sin IA responde `409` sin ninguna llamada;
  - un docente de otro curso y un alumno reciben `403`;
  - sin enunciado, `400`.

Gate de AGENTS §6.D sobre `develop` en `2d86c1d8f` más estos cambios (después la rama avanzó a `f2d2aaf46`, ver abajo):

| Control | Resultado |
|---|---|
| `git diff --check` y `./mvnw clean compile` | OK |
| `./mvnw verify` | BUILD SUCCESS en 1 h 6 min |
| Tests unitarios (`app`) | 7.992, 0 fallas (13 omitidos por la propia suite) |
| Tests de integración (`app`) | 1.621, 0 fallas (31 omitidos por la propia suite) |
| Checkstyle y PMD | 0 violaciones |
| Cobertura de `app` | 96,12 % de instrucciones, 95,91 % de líneas, 85,83 % de ramas |
| `./mvnw compile javadoc:javadoc` | OK |

`RagAlertsPromtoolTest` se excluyó del gate local porque en Windows `bash` resuelve al de WSL; en CI
corre normal.

Después la rama avanzó a `develop` en `f2d2aaf46` (#294 saldo por key, #303, #305 y #306), que ya
usaba la 4.19.0 del OpenAPI: este cambio pasó a la 4.20.0. Sobre esa base se repitieron Checkstyle, PMD,
los tests de este cambio, `OpenApiContractTest`, `ArchitectureTest`, `GatewayOpenAnswerJudgeTest`,
`FakeAiProviderAdapterTest` y los 46 IT del corrector (`OpenAnswer*IT`), todos en verde.

Segunda ronda de revisión: la rama trajo `develop` en `fd0b8a518` (#300, golden set institucional), que ya
usaba la 4.20.0, y este cambio pasó a la 4.21.0. Con el camino con IA apagado, el `409` dejó de decir que
el curso no usa IA, y los errores de la ruta declaran su cuerpo en el OpenAPI. Sobre esa base se
repitieron Checkstyle y PMD (0 violaciones) y, focalizados, los tests del asistente,
`ApiExceptionHandler*Test`, `OpenApiContractTest`, `ArchitectureTest`, `GatewayOpenAnswerJudgeTest`,
`FakeAiProviderAdapterTest`, los de golden set de #300, los `OpenAnswer*IT` y los `*GoldenSet*IT`: todos
en verde. Falta repetir el gate completo (`./mvnw verify` y `jacoco:report`) sobre este merge.

## Responsable

Equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04).
