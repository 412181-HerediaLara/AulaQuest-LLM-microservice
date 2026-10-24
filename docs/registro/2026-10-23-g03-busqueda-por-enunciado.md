# G03 — El corrector busca el material por enunciado (STATEMENT_SEARCH)

Fecha del registro: 2026-10-23. Épica G03 "Corrector de preguntas abiertas teóricas" (Taiga ref 7726),
LLM-EP12-H02 (ref 7730), paso L3 del plan del
[registro del 2026-10-23](2026-10-23-g03-corrector-con-rubrica-del-docente.md).

## Decisión anterior

- Una pregunta abierta **sin `origin`** (cargada a mano o copiada del catálogo, no importada del
  generador) no tenía material de referencia. El camino sin IA la respondía `NO_SUPPORT`, y el camino
  con rúbrica corría sin material (punto A5).
- El contrato con Tema 04 ya preveía `reference_kind: STATEMENT_SEARCH` y lo marcaba como pendiente.
- La búsqueda por enunciado se había acordado el 22/10, cuando el camino con IA decidía por similitud.
  Ese acuerdo se reemplazó el 23/10, pero la búsqueda siguió en el plan.

## Qué cambia

Sin `origin`, el corrector busca el material en el RAG de la cohorte **con el enunciado de la
pregunta**. Lo que encuentra se usa igual que el fragmento del generador:

- en el camino sin IA, para sacar los términos clave y medir la cobertura;
- en el camino con IA, como contexto para la evaluación con la rúbrica del docente.

Con `origin` no cambia nada: sigue el fragmento del borrador aprobado del generador, y si ese origen
no sirve (otra cohorte, documento retirado), sigue saliendo sin material, para no revelar si existe en
otro curso.

## Cómo busca (opción A, elegida por el dueño de Teóricos y LLM)

| Curso | Búsqueda | Modelo | Costo |
|---|---|---|---|
| Con IA confirmada y camino con IA encendido | **Vectorial**: el enunciado se vectoriza con el modelo de embeddings del curso y se buscan los fragmentos más cercanos. Si falla o no encuentra nada que pase el piso, **léxica** | El de la función `embedding` del curso (por defecto `onnx-local`, `multilingual-e5-base`), el mismo con el que se indexó el material | Cuenta en la cuota del corrector (`OPEN_ANSWER_GRADER`, #240). Con `onnx-local` no tiene costo por llamada |
| Sin IA, con el modo sin confirmar o con el camino con IA apagado | **Léxica** sobre el índice del RAG | Ninguno, ni siquiera embeddings locales | Ninguno |

Por qué así:

- **Respeta las dos reglas vigentes.** La del [2026-10-20](2026-10-20-g03-curso-sin-ia-sin-llm.md):
  una cohorte sin IA no usa ningún modelo, ni siquiera embeddings locales. Y la del
  [2026-10-22](2026-10-22-rag-sin-ia-embeddings-locales.md), que permite embeddings locales sin IA
  **solo al dominio RAG**, no al corrector. Por eso, sin IA, la búsqueda es léxica.
- **El mejor material donde más importa.** En un curso con IA el material entra al prompt de la
  rúbrica: la búsqueda vectorial encuentra fragmentos del tema aunque no repitan las palabras exactas
  del enunciado.
- **Nunca deja la corrección sin respuesta.** Si la vectorial falla (proveedor, cuota agotada, modelo
  sin configurar) o no encuentra nada, queda la léxica. Si también falla, la corrección sale igual,
  sin material (`NO_SUPPORT`), nunca un 500.

Alternativa descartada: **léxica siempre**. Es más simple y nunca usa modelos, pero la búsqueda léxica
del RAG usa `plainto_tsquery`, que exige que el fragmento contenga **todas** las palabras de la
consulta. Con un enunciado completo, muchas preguntas sin `origin` seguirían sin material en los cursos
con IA.

Alternativa no propuesta: embeddings locales también en cursos sin IA. Cambia la regla del
2026-10-20 y necesita su propio acuerdo.

## No es el script de similitud

| | Similitud por embeddings (22/10, reemplazada) | Búsqueda por enunciado (esta) |
|---|---|---|
| Qué se vectoriza | La **respuesta del alumno** | El **enunciado** de la pregunta |
| Para qué | **Decidir** si la respuesta era correcta, con umbrales de similitud | **Encontrar** el material del tema, nada más |
| Quién sugiere la nota | El número de similitud | El modelo con la rúbrica del docente (camino con IA) o la cobertura de términos (sin IA) |

Comparten el modelo de embeddings y el índice del RAG. La búsqueda **nunca usa la respuesta del
alumno**: un párrafo copiado de cualquier parte del apunte traería material "parecido" y engañaría a
la corrección.

## Reglas que se mantienen

- Solo documentos **activos** de la cohorte de la ruta: nada retirado ni de otra cohorte.
- Se excluyen los fragmentos con instrucciones embebidas: en la vectorial lo hace el índice
  (`searchTopKExcludingSuspects`) y, además, se revisa cada texto con el mismo detector que el
  material del generador, también los de la léxica.
- Se toman como máximo `top-k` fragmentos (3 por defecto), sin repetidos.

## Configuración (`llm.open-answer.material.*`)

| Variable | Por defecto | Qué fija |
|---|---|---|
| `LLM_OPEN_ANSWER_MATERIAL_TOP_K` | `3` | Cuántos fragmentos se toman como máximo |
| `LLM_OPEN_ANSWER_MATERIAL_VECTOR_MIN_SCORE` | el de `llm.rag.min-score-threshold` (`0.30`) | Piso de similitud de la vectorial: el mismo que usa el RAG para el chat |
| `LLM_OPEN_ANSWER_MATERIAL_LEXICAL_MIN_SCORE` | `0.0` | Piso del score léxico normalizado. Como la léxica exige todas las palabras, cualquier coincidencia sirve |
| `LLM_OPEN_ANSWER_MATERIAL_EMBEDDING_TIMEOUT` | `3s` | Espera máxima para vectorizar el enunciado |

Valores sin sentido (top-k menor que 1, pisos fuera de 0 a 1, timeout no positivo) frenan el arranque.

## Implementación

- `OpenAnswerMaterialSearchPort` (aplicación) y `RagStatementMaterialSearch` (adaptador): documentos
  activos, vectorial dentro del scope del corrector y del curso (así resuelve el modelo del curso y
  cobra en `OPEN_ANSWER_GRADER`), léxica de respaldo, pisos y filtro de instrucciones embebidas.
- `ReferenceMaterialService.referenceFor` recibe el enunciado. Sin `origin`, busca; solo permite la
  vectorial con `llm.open-answer.ai.enabled` y el curso en `AI_ENABLED`.
- `OpenAnswerMaterialCheck`: el aviso de arranque ahora dice que sin el generador solo las preguntas
  con `origin` quedan sin material.
- **Plazo.** La búsqueda corre antes del camino con IA y no cuenta en su plazo
  (`llm.open-answer.ai.deadline`, 15 s). Su vectorización tiene tope propio (`embedding-timeout`, 3 s) y
  el modo del curso sale de la caché del cliente de Cursos (timeout de 1,5 s). Sumado, queda debajo de
  los 25 s del API Gateway. Subir `embedding-timeout` o el plazo del camino con IA achica ese margen.

## Contratos

Sin campos nuevos: `STATEMENT_SEARCH` ya estaba en el contrato. OpenAPI 4.17.1 (solo texto) y el
contrato narrativo con Tema 04 (sección 5) describen la búsqueda.
La fila del corrector en [`09-modo-ia-por-curso.md`](../03-capacidades-de-ia/09-modo-ia-por-curso.md) §4
suma la búsqueda: vectoriza solo con `AI_ENABLED` y, con `NO_AI` o `UNKNOWN`, es léxica.

## Mejora posible, fuera de este cambio

La búsqueda léxica del RAG (`PgLexicalIndexAdapter`) exige todas las palabras de la consulta. Que
acepte coincidencias parciales mejoraría el material sin IA, pero ese código lo comparte el chat del
RAG: se propone aparte, con el equipo que lo usa.

## Evidencia

- `RagStatementMaterialSearchTest`: vectorial con el modelo y la cuota del corrector; sin IA, solo
  léxica y sin modelos; caída a léxica ante falla o sin resultados; pisos, instrucciones embebidas,
  repetidos; sin material activo; falla del RAG sin 500.
- `ReferenceMaterialServiceTest`: sin `origin` busca; vectorial solo con el camino con IA encendido y
  el curso con IA; con `origin` nunca busca.
- `OpenAnswerStatementSearchIT` (PostgreSQL con pgvector): sin IA encuentra el material por léxica sin
  ningún modelo; con IA el material llega a la rúbrica y el embedding cuenta en la cuota del corrector;
  ni un documento retirado ni otra cohorte.
- Gate completo del repositorio, con la evidencia en el PR.

## Responsable

Equipo de LLM (Tema 07), a pedido del dueño de Teóricos (Tema 04).
