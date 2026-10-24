# G03 — Catálogo de rúbricas predefinidas del corrector

Fecha del registro: 2026-10-24. Épica G03 "Corrector de preguntas abiertas teóricas" (Taiga ref 7726),
LLM-EP12-H02 (ref 7730), paso L4 del plan del
[registro del 2026-10-23](2026-10-23-g03-corrector-con-rubrica-del-docente.md).

## Decisión anterior

- D5 del 23/10: las rúbricas predefinidas se versionan en el código de LLM, Teóricos copia su texto al
  elegirlas y guarda de cuál salió (`rubric_ref`). Tema 04 ya guarda `grading_instructions` y
  `rubric_ref` en el `criterion` de la pregunta y los manda en cada corrección.
- Faltaba de dónde sacar las rúbricas: el punto A6 del contrato dejaba abiertos la ruta y quién la
  llama.
- Había una sola rúbrica predefinida, escrita dentro del juez (`GatewayOpenAnswerJudge.DEFAULT_RUBRIC`),
  que se usaba cuando la pregunta no traía `grading_instructions`.

## Qué cambia

`GET /api/llm/v1/open-answer-rubrics` lista el catálogo de rúbricas predefinidas. Lo llama **el editor
de preguntas del docente**, por el API Gateway, con la identidad de usuario que inyecta el Gateway:

1. El editor pide el catálogo.
2. El docente elige una rúbrica y puede editar el texto.
3. El front copia `grading_instructions` y `{ id, version }` al `criterion` del ítem de Tema 04.
4. Desde ahí todo sigue igual: en cada corrección viajan `grading_instructions` y `rubric_ref`.

El back de Tema 04 no cambia ni necesita un scope nuevo: ya recibe del cliente los dos campos y los
guarda.

## Reglas

| Tema | Regla | Por qué |
|---|---|---|
| Alcance | Ruta global, no por curso | El catálogo es el mismo para todos y no trae datos del curso: no hace falta verificar la membresía |
| Quién la lee | `GESTOR`, `PROFESSOR`, `PROFESSOR_READ_ONLY`, `TEACHER`, `DOCENTE` y `ADMIN`. Un alumno o un servicio sin usuario reciben `403` | Las rúbricas son criterio del docente y nunca llegan al alumno |
| Versiones | Solo se lista la versión vigente. Cambiar el texto sube la versión y un `id` nunca se reutiliza | El texto queda copiado en la pregunta, así que una versión nueva no cambia las preguntas que ya la eligieron ni los intentos abiertos |
| `id` | En inglés y kebab-case (`[a-z0-9]+(-[a-z0-9]+)*`), hasta 100 caracteres como `rubric_ref` | Identificador estable del contrato; el título y el texto que ve el docente están en español |
| Por defecto | Exactamente una (`general-criteria`), con el **mismo texto** que usaba el juez | Una sola fuente: el juez la toma del catálogo. Sin cambio de comportamiento |
| `rubric_ref` en el corrector | Sigue siendo solo informativo, sin validarlo contra el catálogo | Si se retira una rúbrica, las preguntas que ya la copiaron siguen corrigiendo |
| Interruptor | Apagada salvo `llm.open-answer.enabled=true`, como la corrección (`404`) | Sin el corrector no tiene uso |
| Modelos | No llama a ningún modelo | Es un catálogo fijo en el código |

Las rúbricas solo las usa el camino con IA. Un curso sin IA corrige por cobertura de términos y la
rúbrica no cambia nada.

## Catálogo inicial

| `id` | Título | Para qué |
|---|---|---|
| `general-criteria` (por defecto) | Criterio general | Cualquier pregunta abierta: responde lo que pide el enunciado, sin errores conceptuales |
| `concept-explanation` | Concepto explicado | Explicar un concepto, no solo nombrarlo |
| `definition-elements` | Definición con sus elementos | Definir algo con sus elementos esenciales; puntaje proporcional a los presentes |
| `comparison` | Comparación | Comparar dos conceptos: al menos una semejanza y una diferencia |
| `applied-example` | Aplicación con ejemplo | Dar un ejemplo propio que aplique bien el concepto y justificarlo |
| `process-steps` | Pasos de un proceso | Describir los pasos de un proceso en el orden correcto |

Los textos están en `PredefinedRubrics` y son genéricos a propósito: el docente los ajusta a su
pregunta después de copiarlos.

## Implementación

- **Dominio:** `PredefinedRubric` (récord con sus reglas) y `PredefinedRubrics` (el catálogo). El
  catálogo se valida al cargar la clase: ids sin repetir y exactamente una por defecto, así un catálogo
  roto frena el arranque.
- **Ruta:** `OpenAnswerRubricController`, con `@OpenAnswerCorrectionEnabled`.
  `OpenAnswerGatewayAuthorization.requireTeacher` exige un usuario con rol docente o `ADMIN`, con los
  mismos roles que el RAG del docente.
- **Juez:** `GatewayOpenAnswerJudge.DEFAULT_RUBRIC` pasa a salir de `PredefinedRubrics.defaultRubric()`.

## Contratos

Sin migración ni dependencias nuevas.

- OpenAPI **4.18.0**, aditivo: la ruta y los esquemas `OpenAnswerRubricCatalog` y
  `OpenAnswerPredefinedRubric`. Las descripciones de `grading_instructions` y `rubric_ref` apuntan al
  catálogo.
- Contrato narrativo con Tema 04: sección 4.7 nueva, ejemplo de `rubric_ref` con un id del catálogo,
  sección 8 y punto A6, que queda abierto solo para el asistente de rúbricas (L5).

## Pendiente

- **L5, asistente de rúbricas:** falta decidir quién lo llama y por qué ruta (A6).
- **Front:** el editor de preguntas tiene que llamar a esta ruta, al final del plan.

## Evidencia

Pruebas focalizadas (`./mvnw -pl app -am test`), 0 fallas:

- `PredefinedRubricTest` (17): formato del id, tope de 100, versión desde 1, textos obligatorios y tope
  de 4000.
- `PredefinedRubricsTest` (5): las seis rúbricas en orden, la por defecto conserva el texto que usaba
  el juez, el catálogo no se puede cambiar, id repetido y exactamente una por defecto.
- `OpenAnswerRubricControllerTest` (9): `200` en `snake_case` para cada rol docente y `ADMIN`, `403`
  para un alumno y para el servicio de Tema 04 sin usuario, `401` sin identidad.
- `GatewayOpenAnswerJudgeTest` (19) y `OpenAnswerCorrectionControllerTest` (11) siguen en verde.
- `OpenAnswerCorrectionIT` (PostgreSQL real, seguridad completa): un docente lista el catálogo sin
  ninguna llamada al modelo y un alumno recibe `403`. Los 41 IT del corrector (`OpenAnswer*IT`) siguen
  en verde.
- `OpenApiContractTest` y `ArchitectureTest` en verde.

Gate de AGENTS §6.D sobre `develop` en `1f86f9165` más estos cambios:

| Control | Resultado |
|---|---|
| `git diff --check` y `./mvnw clean compile` | OK |
| `./mvnw verify` | BUILD SUCCESS en 40 min |
| Tests unitarios (`app`) | 7.942, 0 fallas (13 omitidos por la propia suite) |
| Tests de integración (`app`) | 1.616, 0 fallas (31 omitidos por la propia suite) |
| Checkstyle y PMD | 0 violaciones |
| Cobertura de `app` | 96,11 % de instrucciones, 95,90 % de líneas, 85,82 % de ramas |
| `./mvnw compile javadoc:javadoc` | OK |

Las clases nuevas tienen el 100 % de sus instrucciones cubiertas. `RagAlertsPromtoolTest` se excluyó
del gate local porque en Windows `bash` resuelve al de WSL; en CI corre normal.

## Responsable

Equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04).
