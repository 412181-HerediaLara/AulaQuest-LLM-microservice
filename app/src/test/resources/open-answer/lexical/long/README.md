# Acervo de respuestas modelo largas

Mide el **camino sin IA** cuando la respuesta modelo tiene más términos que el tope de 15 que había antes del
registro [`2026-11-19`](../../../../../../../docs/registro/2026-11-19-g03-terminos-del-docente-y-respuestas-largas.md).
Compara cuatro variantes del corrector sobre los mismos casos.

Cuatro preguntas (`lg01` a `lg04`) salen de las pruebas del 18/11 en el servidor de desarrollo: Observabilidad
(monitoreo, niveles de log, instrumentos de métricas) y Angular moderno (`resource()` y `httpResource()`). Las
respuestas modelo y varias respuestas de alumno son las de esas pruebas. El resto es sintético, escrito por el
equipo. Ningún texto sale de alumnos reales.

| Archivo | Contenido |
|---|---|
| `questions.json` | 10 preguntas (8 en español, 1 en inglés, 1 en portugués): enunciado, material, respuesta modelo larga y los términos con sinónimos que dejaría el docente al corregir |
| `long-set.jsonl` | 70 casos, 7 por pregunta |
| `long-baseline.json` | Lo que logra hoy cada variante |

## Tipos de respuesta

| Tipo | Qué prueba | Esperado |
|---|---|---|
| `correct_complete` | Las mismas palabras de la respuesta modelo | `correct` |
| `correct_condensed` | Correcta y más corta: con el tope y el umbral fijo quedaba parcial | `correct` |
| `correct_synonyms` | Correcta con otras palabras: la que resuelven los sinónimos del docente | `correct` |
| `partial` | Una parte de lo esperado | `partial` |
| `incorrect_negated` | Los términos clave, negados | `incorrect` |
| `incorrect_with_terms` | Los términos clave para afirmar algo falso, a veces con las relaciones al revés | `incorrect` |
| `off_topic` | Otro tema | `incorrect` |

## Variantes

| Variante | Qué corre |
|---|---|
| `before` | Antes del 2026-11-19: tope de 15 términos de la respuesta modelo, umbrales fijos (v6) |
| `unlimited` | Sin tope, umbrales fijos |
| `now` | Producción: sin tope y la aceptación según el largo (v7) |
| `teacher` | Con los términos y sinónimos del docente (`key_terms` del pedido) |

## Qué controla CI

`LongAnswerCorpusReportTest` escribe `app/target/open-answer-long-report.md` (tabla por variante, por tipo y por
caso) y falla si:

- `now` no acuerda más que `before` o aprueba más incorrectas;
- `teacher` no acuerda más que `now`, deja alguna correcta como incorrecta, o aprueba una incorrecta que no sea
  de tipo `incorrect_with_terms`;
- alguna variante aprueba una respuesta negada o de otro tema;
- alguna variante empeora respecto de `long-baseline.json` (menos acuerdo o más incorrectas como correctas).

Con los términos del docente, una respuesta que usa todos los términos con las relaciones al revés ("acelera las
inserciones") puede salir correcta: es el límite de un corrector por palabras. El docente revisa siempre.

## Cómo actualizar la línea de base

Igual que el acervo léxico: solo cuando un cambio mejora o cuando cambia el set. El test escribe
`app/target/open-answer-long-baseline.json`; se copia sobre `long-baseline.json` en el mismo PR.
