# Esquema de las preguntas teóricas del generador (EP-11 · H02)

> **Estado:** propuesto para la demo local. Tema 04 lo confirma antes de la entrega (historia ref 4620).
> Tarea ref 4622. Código: `domain/generator` y `application/service/generator/QuestionJsonReader`.

## Qué devuelve el modelo (una pregunta por llamada)

Un objeto JSON. Los campos desconocidos se ignoran; los que faltan o tienen otro tipo hacen inválida la
pregunta. La dificultad no la pide el modelo: la fija el plan del parcial.

| Tipo (`type`) | Campos propios | Reglas |
|---|---|---|
| `MULTIPLE_CHOICE` | `options`, `correctOptionIndex` | exactamente N opciones distintas; un índice existente (desde 0) |
| `TRUE_FALSE` | `correctAnswer` (booleano) | sin opciones |
| `SHORT_ANSWER` | `correctAnswer` (texto) | una sola palabra, sin espacios |
| `OPEN_ANSWER` | `expectedAnswer` | respuesta guía; la corrige el docente |
| `MATCHING` | `pairs` (lista de `{left, right}`) | entre 2 y 8 pares; los elementos de cada lado, distintos entre sí |
| `ORDERING` | `orderedItems` | entre 3 y 8 elementos distintos, en el orden correcto |
| `MISSING_WORD` | `text`, `gaps` (lista de `{options, correctIndex}`) | `text` con los mismos límites que el enunciado; entre 1 y 5 huecos; un `___` en `text` por hueco; entre 2 y N opciones distintas por hueco y un índice existente |
| `NUMERIC` | `expectedValue`, `tolerance` (números JSON) | `tolerance` mayor o igual a 0; `expectedValue` tiene que aparecer en el fragmento (ver respaldo) |
| `CLOZE` | `text`, `blanks` (lista de `{type, ...}`) | `text` con los mismos límites que el enunciado; entre 2 y 5 huecos; un `___` en `text` por hueco; cada hueco es `MULTIPLE_CHOICE` (`options`, `correctOptionIndex`), `SHORT_ANSWER` (`correctAnswer`) o `NUMERIC` (`expectedValue`, `tolerance`) y cumple las reglas de ese tipo; el modelo no propone `points`: si lo manda se ignora y cada hueco vale 1 (solo la edición del docente lo cambia, con un número mayor que 0) |

Todos llevan `type` (debe coincidir con el lugar del plan) y `statement` (enunciado).

```json
{"type":"MULTIPLE_CHOICE","statement":"¿Qué garantiza ...?","options":["a","b","c","d"],"correctOptionIndex":2}
{"type":"TRUE_FALSE","statement":"Un índice hash ordena las claves.","correctAnswer":false}
{"type":"SHORT_ANSWER","statement":"¿Cómo se llama el proceso de ...?","correctAnswer":"normalización"}
{"type":"OPEN_ANSWER","statement":"Explique ...","expectedAnswer":"Debe mencionar ..."}
{"type":"MATCHING","statement":"Uní cada estructura con su política.","pairs":[{"left":"Pila","right":"LIFO"},{"left":"Cola","right":"FIFO"}]}
{"type":"ORDERING","statement":"Ordená los pasos.","orderedItems":["Calcular el hash","Ubicar la posición","Agregar la clave"]}
{"type":"MISSING_WORD","statement":"Completá.","text":"Una pila apila y ___.","gaps":[{"options":["desapila","encola"],"correctIndex":0}]}
{"type":"NUMERIC","statement":"¿Qué puerto usa HTTPS?","expectedValue":443,"tolerance":0}
{"type":"CLOZE","statement":"Completá.","text":"Se ___ al superar ___.","blanks":[{"type":"SHORT_ANSWER","correctAnswer":"redimensiona"},{"type":"NUMERIC","expectedValue":0.75,"tolerance":0}]}
```

Los tres últimos tipos se sumaron el 2026-10-22 ([registro](../registro/2026-10-22-generador-tipos-emparejar-ordenar-completar.md)). En el borrador viajan en snake_case (`pairs`, `ordered_items`, `text`, `gaps` con `correct_index`), con la misma forma que el banco de Tema 04. El prompt para el modelo pide entre 3 y 6 pares o elementos y entre 1 y 3 huecos; la validación acepta un margen mayor.

`NUMERIC` y `CLOZE` se sumaron después ([registro](../registro/2026-10-22-generador-tipos-numerica-cloze.md), instrucciones `generator-theory-v3`). En el borrador viajan como `expected_value` y `tolerance` y como `text` y `blanks`; cada hueco lleva `type`, `points` y los campos de su tipo con los mismos nombres que la pregunta (`options` y `correct_option_index`, `expected_answer`, o `expected_value` y `tolerance`). El modelo no propone puntaje: cada hueco vale 1 y el docente lo edita. El prompt pide entre 2 y 3 huecos; la validación acepta hasta 5.

**Respaldo en el fragmento (`AnswerGrounding`):** además de la palabra de `SHORT_ANSWER`, el valor de `NUMERIC` tiene que aparecer en el fragmento. Se compara por valor y admite coma o punto decimal: 0.75 queda respaldado por "0,75" y 8 por "8,0", pero no por "8,5", "443" ni "IPv8". En `CLOZE` se revisan los huecos de palabra y numéricos, y el error indica el número de hueco. La edición del docente no pasa por este control.

Un cerco de código (```` ```json ````) alrededor del objeto se tolera y se descarta.

## Pregunta ya armada

`GeneratedQuestion` = enunciado + contenido del tipo (`QuestionAnswer`) + dificultad del plan + copia del
fragmento fuente (id, documento, página, posición y texto). Sumar un tipo es agregar un valor a
`QuestionType`, una variante a `QuestionAnswer` y su lectura; los tipos existentes no cambian.

## Límites configurables (`llm.generator.*`)

Todos tienen valor por defecto y se pueden cambiar por propiedad o variable de entorno
(`LLM_GENERATOR_*`); ver `application.yml` y `GeneratorLimits`.

| Propiedad | Defecto | Qué limita |
|---|---|---|
| `max-questions` | 30 | preguntas por pedido |
| `max-documents` | 5 | documentos por pedido |
| `max-focus-topic-chars` | 200 | largo del tema de foco |
| `max-instructions-chars` | 1000 | largo de las indicaciones libres |
| `statement-min-chars` / `statement-max-chars` | 10 / 500 | largo del enunciado |
| `choice-options` | 4 | opciones de la opción múltiple |
| `option-max-chars` | 200 | largo de cada opción |
| `single-word-max-chars` | 40 | largo de la respuesta de una palabra |
| `essay-answer-min-chars` / `essay-answer-max-chars` | 20 / 1000 | largo de la respuesta guía |

Los límites inválidos (cero, mínimo mayor que máximo, menos de 2 opciones) se rechazan al armar
`GeneratorLimits`.

## Validación y regeneración (tarea ref 4626)

Cada respuesta del modelo se lee contra este esquema y, para `SHORT_ANSWER`, la respuesta tiene que
aparecer en el fragmento fuente (sin distinguir mayúsculas ni acentos). Si falla, se vuelve a pedir la
pregunta indicándole al modelo los errores, hasta 3 regeneraciones después del primer intento (4
llamadas como máximo por pregunta). Pasado el tope la pregunta queda fallida con sus motivos y el resto
del borrador sigue. Las fallas del gateway (presupuesto diario, timeout, proveedor caído) no cuentan
como pregunta fallida: cortan el pedido para que el trabajo lo reintente.

## Prompt y modelo (tareas ref 4625 y 4629)

- El prompt vive en `QuestionPrompt` y su versión en `QuestionPrompt.VERSION`; cada borrador la registra
  junto con el modelo, el proveedor, las llamadas y los tokens (`ModelUsage`). Cambiar el texto del prompt
  obliga a subir la versión.
- El material, el tema de foco y las indicaciones del docente viajan entre etiquetas (`<fragmento>`,
  `<tema>`, `<indicaciones>`) como dato; las etiquetas propias se descartan si aparecen dentro del dato.
- La llamada pasa por el AI Gateway con la función `generator` (`GatewayQuestionModel`), sin modificarlo:
  `ModelInvocationService` no sirve a esta función porque `ModelResponseSchema` solo conoce al tutor y al
  evaluador, así que el adaptador usa el mismo `GatewayExecutor` y valida el JSON en código del generador.
- **El modelo se asigna sin redesplegar**, con `PUT /api/llm/model-assignments/generator` y el id de un
  despliegue existente. Sin asignación, el pedido falla con "la función generator no tiene modelo
  asignado". No hace falta ninguna migración.

## Indicaciones, tema de foco y material como dato no confiable

El tema de foco y las indicaciones del docente, y el material del curso, entran al modelo como **dato**,
nunca como instrucción: viajan entre las etiquetas `<tema>`, `<indicaciones>` y `<fragmento>` del prompt
(`application/service/generator/QuestionPrompt.java`), que además descarta las etiquetas propias si
aparecen dentro del dato. Sobre ese dato se aplican dos decisiones distintas: **al texto del docente se lo
puede rechazar**; **al fragmento del material solo se lo marca**. La tabla detector-por-detector está en
[`07-proteccion-contra-inyeccion.md`](07-proteccion-contra-inyeccion.md); acá se explica el efecto.

### Qué se rechaza del pedido

`domain/generator/GenerationRequestValidator.java` valida, además del reparto y los documentos, el texto
libre del docente:

| Regla | Efecto | Método |
|---|---|---|
| Tema de foco > `max-focus-topic-chars` (200 por defecto) | `400` con el tope | `validateScope` |
| Indicaciones > `max-instructions-chars` (1000 por defecto) | `400` con el tope | `validateInstructions` |
| Delimitadores falsos de roles (`<system>`, `[INST]`, `<<SYS>>`, `<|im_start|>`, líneas `system:`) | `400`, motivo general `FOCUS_TOPIC_NOT_ALLOWED` / `INSTRUCTIONS_NOT_ALLOWED` | `UntrustedTextScreen.rejectionReason` (domain/ai) |
| Base64 que decodifica a texto legible | `400`, el mismo motivo general | `UntrustedTextScreen.rejectionReason` (domain/ai) |

El rechazo **no repite el texto** enviado ni distingue qué detector saltó, y la lista de palabras clave del
tutor **no** se aplica al docente (un curso de seguridad escribe "vulnerabilidad", "exploit" o "inyección
SQL"). La respuesta es un `ProblemDetail` (RFC 7807) con `error: validation_error` y `violations`
(`adapter/in/web/ApiExceptionHandler.java`); el pedido no se crea y no consume cupo. Un ejemplo de `400`:

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "El pedido de generación no es válido",
  "instance": "/api/llm/v1/courses/22222222-2222-2222-2222-222222222222/generation-requests",
  "requestId": "8f2c1a90",
  "error": "validation_error",
  "violations": ["El tema de foco contiene texto no permitido"]
}
```

### Qué se marca en el material

Ningún detector bloquea un fragmento: `UntrustedTextScreen.hasEmbeddedInstructions` lo marca para revisión
y el borrador lo expone como `source.instruction_suspect` en `GET …/draft`
(`adapter/in/web/GenerationDraftController.java`; campo `source.instruction_suspect` del contrato). Es una
**advertencia para el docente**, no un descarte: la generación sigue y la decisión de aprobar o descartar la
toma la persona que revisa.

### Qué no puede cambiar el texto

La cantidad, el tipo y la dificultad de cada pregunta los fija el **plan** en código, no el modelo: cada
lugar del plan viaja a `QuestionPrompt.system` con su tipo y dificultad, y `QuestionGenerationService` hace
una llamada por lugar. Toda pregunta sale de su fragmento: `domain/generator/AnswerGrounding.java` comprueba
que la respuesta de una palabra aparezca en el texto fuente. Ni el texto del docente ni el del material
cambian el plan, el tipo, la cohorte, el material elegido ni la regla de la fuente.

### Salida: descarte y regeneración por fuga de prompt

Antes de aceptar una respuesta, `application/service/generator/QuestionGenerationService.java` la descarta y
la vuelve a pedir (hasta `MAX_REGENERATIONS` = 3 después del primer intento) si reproduce frases del prompt
de sistema (`domain/rag/PromptLeakCheck.leaks`), no cumple el esquema (`QuestionJsonReader`) o no está
respaldada (`AnswerGrounding`). Pasado el tope, la pregunta queda fallida con sus motivos y el resto del
borrador sigue.

## Tipos de pregunta: implementados y posibles

Lista de tipos de pregunta que pidió el equipo (la misma que ofrece Moodle). La primera versión quedó en
cuatro tipos, decididos el 01/10/2026; el 2026-10-22 se sumaron emparejar, ordenar y completar huecos, y el
2026-10-22 también numérica y Cloze.

| Tipo | Estado | Nota |
|---|---|---|
| Opción múltiple | implementado | `MULTIPLE_CHOICE` |
| Verdadero/Falso | implementado | `TRUE_FALSE` |
| Respuesta corta | parcial | `SHORT_ANSWER` solo acepta una palabra, sin espacios |
| Respuesta abierta | implementado | `OPEN_ANSWER`, la corrige el docente |
| Emparejamiento | implementado | `MATCHING` |
| Poner en orden | implementado | `ORDERING` |
| Elige la palabra perdida | implementado | `MISSING_WORD` |
| Numérica | implementado | `NUMERIC`; el valor tiene que aparecer en el fragmento y el margen lo propone el modelo (editable). Con material sin números la pregunta queda fallida |
| Respuestas anidadas (Cloze) | implementado | `CLOZE`; huecos de opción múltiple, palabra o numérica, con 1 punto cada uno (editable) |
| Calculada, calculada opción múltiple, calculada simple | descartado por ahora | usan variables con comodines y fórmulas: no salen de un fragmento y obligan a cambiar la regla de la fuente |
| Emparejamiento aleatorio | descartado | el banco de Tema 04 no permite crearlo con `POST /items`: se arma con preguntas `SHORT_ANSWER` del banco |
| Arrastrar y soltar (marcadores o imagen) | descartado | necesita una imagen y coordenadas; el generador trabaja con texto |

Sumar uno de los pendientes sigue el procedimiento de "Pregunta ya armada": un valor en `QuestionType`,
una variante en `QuestionAnswer`, su lectura y validación, y una versión nueva del prompt. Además
Tema 04 tiene que confirmar el esquema ampliado (historia ref 4620).

## Fuera de esta tarea

El filtro por cohorte y por material vigente lo hace el puerto `GeneratorMaterialPort`; hoy solo existe
su adaptador en memoria. El adaptador sobre las tablas del RAG y los fragmentos de evaluaciones anteriores
(`usedFragmentIds`) quedan para la historia ref 5362. El cableado como bean, el pedido y el trabajo ya
están en la H01 (`GenerationJobConfiguration`, `GenerationRequestController`, `GenerationJobRunner`) y
la revisión y aprobación del borrador en la H03
([`06-revision-y-aprobacion.md`](06-revision-y-aprobacion.md)).
