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
| `SINGLE_WORD` | `correctAnswer` (texto) | una sola palabra, sin espacios |
| `ESSAY` | `expectedAnswer` | respuesta guía; la corrige el docente |

Todos llevan `type` (debe coincidir con el lugar del plan) y `statement` (enunciado).

```json
{"type":"MULTIPLE_CHOICE","statement":"¿Qué garantiza ...?","options":["a","b","c","d"],"correctOptionIndex":2}
{"type":"TRUE_FALSE","statement":"Un índice hash ordena las claves.","correctAnswer":false}
{"type":"SINGLE_WORD","statement":"¿Cómo se llama el proceso de ...?","correctAnswer":"normalización"}
{"type":"ESSAY","statement":"Explique ...","expectedAnswer":"Debe mencionar ..."}
```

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

Cada respuesta del modelo se lee contra este esquema y, para `SINGLE_WORD`, la respuesta tiene que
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

## Tipos posibles a futuro (no implementados)

Lista de tipos de pregunta que pidió el equipo (la misma que ofrece Moodle). **No se implementa ninguno
por ahora**: la primera versión queda en los cuatro tipos de arriba, decididos el 01/10/2026.

| Tipo | Estado | Nota |
|---|---|---|
| Opción múltiple | implementado | `MULTIPLE_CHOICE` |
| Verdadero/Falso | implementado | `TRUE_FALSE` |
| Respuesta corta | parcial | `SINGLE_WORD` solo acepta una palabra, sin espacios |
| Respuesta abierta | implementado | `ESSAY`, la corrige el docente |
| Emparejamiento | pendiente | se puede generar desde un fragmento |
| Poner en orden | pendiente | se puede generar desde un fragmento |
| Elige la palabra perdida | pendiente | se puede generar desde un fragmento |
| Numérica | pendiente | se puede generar desde un fragmento |
| Respuestas anidadas (Cloze) | pendiente | se puede generar desde un fragmento |
| Calculada, calculada opción múltiple, calculada simple | descartado por ahora | usan variables con comodines y fórmulas: no salen de un fragmento y obligan a cambiar la regla de la fuente |
| Emparejamiento aleatorio | descartado por ahora | arma el ejercicio sacando preguntas cortas de un banco: no es un tipo que se genere |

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
