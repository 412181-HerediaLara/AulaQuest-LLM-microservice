# Generador — tres tipos nuevos: emparejar, ordenar y completar huecos

Fecha: 2026-10-22. Épica «EP-11 · Generador de preguntas teóricas».
Contrato `llm-service.openapi.yaml` 4.8.0 → 4.9.0, solo agregado. Sin migración ni configuración nueva.

## Decisión anterior

El generador producía 4 de los 15 tipos del banco de Tema 04: `MULTIPLE_CHOICE`, `TRUE_FALSE`,
`SHORT_ANSWER` y `OPEN_ANSWER`. Los demás figuraban como pendientes o descartados en
[el esquema de preguntas](../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md).

## Motivo

Se pidió que el generador produzca más tipos del banco. De los 11 que faltaban, se eligieron los que mejor
salen de un apunte de texto y que el banco de Tema 04 ya acepta y valida.

| Tipo | Decisión | Motivo |
|---|---|---|
| `MATCHING`, `ORDERING`, `MISSING_WORD` | Implementados | Salen bien de un fragmento de texto |
| `NUMERIC` | Segunda etapa | Solo sirve si el material tiene datos numéricos; hay que definir el margen de error |
| `CLOZE` | Segunda etapa | Cada hueco tiene su propio subtipo, criterio y peso: más difícil de generar, validar y revisar |
| `CALCULATED`, `CALCULATED_SIMPLE`, `CALCULATED_MULTIPLE_CHOICE` | Descartados | Necesitan fórmulas válidas en el formato del banco y casi no aplican a programación |
| `DRAG_AND_DROP_MARKERS`, `DRAG_AND_DROP_IMAGE` | Descartados | Necesitan una imagen y coordenadas; el generador trabaja con texto |
| `RANDOM_MATCHING` | Descartado | El banco de Tema 04 no permite crearlo con `POST /items`; se arma con preguntas `SHORT_ANSWER` |

## Regla vigente

Formas, iguales a las del banco de Tema 04 para que el front convierta directo:

| Tipo | Lo que devuelve el modelo (camelCase) | Borrador y edición (snake_case) | Reglas |
|---|---|---|---|
| `MATCHING` | `pairs: [{left, right}]` | `pairs: [{left, right}]` | 2 a 8 pares; cada lado sin repetidos |
| `ORDERING` | `orderedItems` | `ordered_items` | 3 a 8 elementos distintos, en el orden correcto |
| `MISSING_WORD` | `text`, `gaps: [{options, correctIndex}]` | `text`, `gaps: [{options, correct_index}]` | 1 a 5 huecos; un `___` en `text` por hueco; 2 a 4 opciones distintas por hueco y un índice existente |

- El prompt pide entre 3 y 6 pares o elementos y entre 1 y 3 huecos; la validación acepta un margen mayor.
- Una respuesta que no cumple se regenera con los errores, igual que los otros tipos.
- La edición del docente pasa por la misma validación.
- La versión de las instrucciones pasa a `generator-theory-v2`: el texto de los cuatro tipos anteriores no
  cambió, pero el prompt suma los formatos nuevos.
- Sin migración: el tipo se guarda como texto (`VARCHAR(20)`) y la respuesta como JSON.

## Qué cambia en cada lado

- **`llm-service`:** este cambio.
- **Front:** mostrar y editar cada tipo nuevo en el borrador, y convertirlo al banco al importar. Hoy la
  conversión del front (`question-import.ts`) solo conoce los cuatro tipos anteriores y marca los demás como
  no soportados. La conversión está en
  [el contrato con Tema 04](../contracts/equipos/tema-04-desafios-teoricos.md).
- **Tema 04:** nada. El banco ya acepta y valida esos tipos, y el import con `origin` funciona igual.

## Archivos

- Dominio: `QuestionType` (3 valores) y `QuestionAnswer` (`Matching`, `Pair`, `Ordering`, `MissingWord`, `Gap`).
- Lectura y validación: `StructuredAnswerReader` (nuevo) y `QuestionJsonReader`.
- Prompt: `QuestionPrompt` (formatos nuevos y versión `v2`).
- Persistencia: `JdbcGenerationDraftStore`.
- API: `GenerationDraftController` y `DraftReviewService` (edición).
- Proveedor simulado: `GeneratorQuestionFactory`, para la demo.
- Contrato: `llm-service.openapi.yaml` 4.9.0.
- Docs: `04-esquema-preguntas-teoricas.md`, `05-pedido-de-generacion.md`, `tema-04-desafios-teoricos.md`,
  `ejemplo-contrato-preguntas-teoricas-tema-04.md` y su JSON de prueba.

## Evidencia de prueba

- Tests unitarios del generador y del contrato en verde (558, después del merge de `develop` y de la revisión), con casos nuevos:
  - `QuestionJsonReaderTest`: lectura válida de los tres tipos y cada regla que rechaza (cantidad,
    repetidos, vacíos, marcadores y huecos, índice inválido o no entero).
  - `GenerationDraftControllerTest`: el borrador devuelve `pairs`, `ordered_items`, `text` y `gaps` en
    snake_case, y la edición los recibe.
  - `DraftReviewServiceTest`: la edición de los tres tipos pasa por la validación; una edición sin sus campos
    se rechaza y no se guarda.
  - `FakeAiProviderAdapterTest`: el proveedor simulado arma los tres tipos válidos.
  - `ContractExampleTest`: el ejemplo de contrato tiene los siete tipos y cada uno pasa la validación real.
- `JdbcGenerationDraftStoreIT` (Postgres en Testcontainers, 11 tests): los tres tipos se guardan y se leen sin
  perder la estructura.
- Tests del contrato (`OpenApi*`, `Contract*`) en verde. Checkstyle y PMD sin violaciones.
- **Prueba local de punta a punta** con la imagen de esta rama y la de Tema 04 (`develop`), con Cursos,
  gateway y modelo simulados:
  - pedido de 3 preguntas (`matching`, `ordering`, `missing_word`): `READY`, una de cada tipo;
  - editar el emparejar con pares repetidos: `400` con el motivo; con pares válidos: `200`;
  - aprobar las tres y el conjunto: `APPROVED`;
  - importarlas al banco de Tema 04 con la conversión documentada: `201` las tres, y el banco validó pares,
    orden y huecos; importar otra vez: `200` con el mismo ítem.

## Ajustes por la revisión del PR

- **Elementos nulos en la edición:** `"pairs": [null]`, `"gaps": [null]` o una opción nula respondían 500. Ahora
  llegan vacíos y la validación los rechaza con 400.
- **Lectura estricta de los tipos nuevos:** si el JSON guardado de emparejar, ordenar o completar está
  incompleto, la lectura falla en lugar de asumir valores (por ejemplo, la opción 0 como correcta). La
  conversión de respuestas a JSON pasó a su propia clase (`DraftAnswerJson`). La lectura detecta campos
  ausentes o de otro tipo; no rechaza una lista o un texto vacíos, porque eso ya lo garantiza la validación
  al escribir: ninguna respuesta se guarda sin pasar por `QuestionJsonReader`.
- **Largo de `text` en completar:** usa los mismos límites que el enunciado (10 a 500), a propósito.
- Tests nuevos: elementos nulos (incluido un hueco vacío), edición inválida de ordenar, más huecos que el
  máximo y un dato roto en la base. `DraftAnswerJsonTest` cubre además la serialización de los siete tipos,
  las formas viejas de los cuatro originales y el rechazo de campos faltantes o con tipo incorrecto.

## Qué no cubre

- No se probó con el modelo real: la calidad de las preguntas de estos tipos está por medir.
- El front no muestra ni importa todavía los tipos nuevos.
- El gate completo (`./mvnw verify` con cobertura) queda para CI.
