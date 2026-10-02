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

## Fuera de esta tarea

Que la respuesta esperada aparezca en el fragmento, la regeneración con el error (hasta 3 veces) y el
filtro por cohorte de un adaptador real son de las tareas ref 4626 y 4627.
