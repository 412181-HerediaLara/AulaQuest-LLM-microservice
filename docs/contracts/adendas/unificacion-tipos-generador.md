# Unificación de tipos del generador con el banco de teóricos

> **Estado:** implementado. LLM en `1616015dd` (rama `feature/unificar-tipos-generador`), front en `238a013a0`. Pendiente: `./mvnw verify` completo y prueba E2E. Ver [`estado-y-pendientes.md`](../../estado-y-pendientes.md).
> **Método:** SDD (proposal → spec → design → tasks).
> **Afecta:** `llm-service` (contrato del generador) y el front de teóricos (G04).
> **No afecta:** el back de teóricos, que ya tiene `SHORT_ANSWER` y `OPEN_ANSWER` en `ItemType`.

---

## 1. Proposal

### Decisión

El generador de preguntas usa los nombres de tipo del banco de teóricos (`ItemType` de `tpi-theoristcal-challenge`).

| Generador (hoy) | Generador (nuevo) | Banco |
|---|---|---|
| `SINGLE_WORD` | `SHORT_ANSWER` | `SHORT_ANSWER` |
| `ESSAY` | `OPEN_ANSWER` | `OPEN_ANSWER` |
| `MULTIPLE_CHOICE`, `TRUE_FALSE` | sin cambio | sin cambio |

- **Corte directo.** No hay alias de contrato: el renombre se hace en LLM y front en la misma ventana de despliegue.
- **Versión:** OpenAPI 3.21.0 → **4.0.0**. El cambio rompe el wire, así que por semver es mayor.
- **Motivo.** Hoy el mismo tipo tiene dos nombres. El front traduce `SINGLE_WORD→SHORT_ANSWER` y `ESSAY→OPEN_ANSWER` en `question-import.ts` (líneas 67-76). Con el renombre esa traducción deja de hacer falta.

### Costo y ajustes de documentación

- La adenda [`snake-case-wire.md`](snake-case-wire.md) decía que los valores de enum no cambian (§5 y §7). Se corrige en este mismo cambio, con referencia a este documento.
- Los contratos del equipo que nombran los tipos viejos se actualizan: [`tema-04-desafios-teoricos.md`](../equipos/tema-04-desafios-teoricos.md) (tablas de tipos y mapeo) y los docs de capacidades de IA (`03-capacidades-de-ia/04-esquema-preguntas-teoricas.md`, `05-pedido-de-generacion.md`).

### Fuera de alcance

- **Alcance de tipos (decisión del 2026-10-20):** el generador produce **4 de los 15 tipos** del banco: `MULTIPLE_CHOICE`, `TRUE_FALSE`, `SHORT_ANSWER` y `OPEN_ANSWER`. Esta unificación **no agrega tipos nuevos**; solo alinea los nombres de dos de ellos. Quedan fuera del generador por ahora: `MATCHING`, `ORDERING`, `NUMERIC`, `MISSING_WORD`, `CLOZE`, `RANDOM_MATCHING`, `DRAG_AND_DROP_MARKERS`, `DRAG_AND_DROP_IMAGE` y los `CALCULATED*`. Agregar cualquiera de ellos es un cambio aparte, con su propio contrato y pruebas.
- Las claves de configuración internas `single-word-max-chars` y `essay-answer-min-chars` / `essay-answer-max-chars` (`application.yml`). No son contrato; se mantienen.
- Los tipos calculados y los excluidos (`RANDOM_MATCHING`, `DRAG_AND_DROP_MARKERS`, `DRAG_AND_DROP_IMAGE`): se tratan en otra entrega.

### Quién lo usa (verificado en el repo)

- **Front de teóricos (G04):** consume los nombres del generador.
- **LLM:** los produce.
- **Back de teóricos:** no consume los nombres del generador. Su cliente del LLM (`LlmCorrectionClient`) solo envía correcciones de respuestas abiertas.
- **Eventos Kafka:** no se encontró ningún campo con esos valores.

---

## 2. Spec

| Id | Escenario | Resultado esperado |
|---|---|---|
| S1 | Pedido con `type_percent: { short_answer: 30 }` | Borradores de tipo `SHORT_ANSWER` |
| S2 | Pedido con `type_percent: { single_word: 30 }` | 400 (ProblemDetail). Sin alias de contrato |
| S3 | Borrador `OPEN_ANSWER` importado al banco | `payload.instructions = statement`, `criterion.rubric = expected_answer` |
| S4 | Borrador `SHORT_ANSWER` importado al banco | `criterion.answers = [expected_answer]`, sin traducción |
| S5 | Front con idioma es o en | Etiquetas `theoretical.generator.types.SHORT_ANSWER` y `...OPEN_ANSWER` |
| S6 | Borrador guardado con `SINGLE_WORD` o `ESSAY` | Se lee y se muestra como `SHORT_ANSWER` u `OPEN_ANSWER`. No falla |

---

## 3. Design

### Decisión sobre borradores existentes: lectura tolerante (opción B)

`JdbcGenerationDraftStore` lee la columna `question_type` con `QuestionType.valueOf(...)` (línea 429). Un borrador guardado con un nombre viejo fallaría al leerse.

Opciones evaluadas:

| Opción | Qué hace | Por qué sí o no |
|---|---|---|
| A. Migración Flyway que reescribe `question_type` | Datos consistentes | Requiere instrucción explícita (`AGENTS.md` §3.1) |
| **B. Lectura tolerante en el store** | Al leer, mapea `SINGLE_WORD→SHORT_ANSWER` y `ESSAY→OPEN_ANSWER`. No toca datos ni esquema | **Elegida.** Es interna (no es contrato) y se puede retirar después |
| C. Borrar borradores viejos | Simple | Destructiva; requiere confirmación explícita |

Detalle de B: el mapeo vive en el adaptador de persistencia, nunca en el JSON del wire. Un nombre viejo no sale hacia el front ni se acepta en un pedido.

### LLM (`LLM\tpi-llm`)

- `docs/contracts/llm-service.openapi.yaml`: enums de `type` y de `type_percent`. Subir la versión del contrato.
- `app/.../domain/generator/QuestionType.java`: renombrar `SINGLE_WORD`→`SHORT_ANSWER` y `ESSAY`→`OPEN_ANSWER`.
- `app/.../application/service/generator/QuestionPrompt.java`: textos del prompt que nombran el tipo.
- `app/.../application/service/generator/QuestionJsonReader.java`: aceptar solo los nombres nuevos.
- `app/.../adapter/in/web/TypePercentDeserializer.java`: claves `short_answer` y `open_answer`.
- `app/.../adapter/out/persistence/JdbcGenerationDraftStore.java`: lectura tolerante (opción B).
- `provider-fake/.../GeneratorQuestionFactory.java`: casos del `switch` y constantes `TYPE_SINGLE_WORD` y `TYPE_ESSAY`.
- Tests: `QuestionPromptTest`, `QuestionJsonReaderTest`, `GeneratorValueObjectsTest`, `GenerationSpecTest`, `GenerationFixtures`, `GenerationRequestEnumKeysTest`, `FakeOnlyQuestionModelTest`, `FakeAiProviderAdapterTest`, `JdbcGenerationDraftStoreIT`, `src/test/resources/contract-example/theory-question-set.example.json` y `docs/01-vision-alcance-y-entrega/03-entregas/ejemplo-contrato-preguntas-teoricas-tema-04.md`.

### Front (`TP-PIV\2026-PIV-TPI-FE`)

- `data-access/question-generator.models.ts`: `GeneratedQuestionType`, `GENERATED_QUESTION_TYPES`, `GENERATED_QUESTION_TYPE_LABELS`, `TYPE_PERCENT_FIELD` (`singleWord`→`shortAnswer`, `essay`→`openAnswer`) y la documentación de `expectedAnswer`.
- `data-access/question-import.ts`: los dos casos pasan a ser directos.
- `data-access/draft-review.rules.ts` y `data-access/question-generator.rules.ts`.
- `ui/generation-request-form` y `ui/draft-question-card`.
- `src/assets/i18n/es.json` y `en.json`: claves `theoretical.generator.types.*`.
- Specs de los archivos anteriores.
- `docs/hu92-ai-question-generation.md`.

### Teóricos (`TP-PIV\tpi-theoristcal-challenge`)

Sin cambios de código. `ItemType` ya define `SHORT_ANSWER` y `OPEN_ANSWER`.

---

## 4. Tasks (orden de ejecución)

1. **Documentación y aviso (primero, para que el equipo lo vea antes del código).**
   - Esta nota y la corrección de `snake-case-wire.md` (§5 y §7).
   - Actualizar `tema-04-desafios-teoricos.md` y los docs de capacidades de IA.
   - Avisar a los equipos de LLM y de teóricos (G04).
2. **LLM:** versión del OpenAPI, enum, prompt, reader, deserializer, fake, lectura tolerante del store y tests. Gate del PR: `./mvnw verify` (ver `AGENTS.md` §6.D).
3. **Front:** modelos, importación directa, UI, i18n, specs y `hu92-ai-question-generation.md`.
4. **Verificación cruzada:** generar con el proveedor fake, importar al banco y confirmar `SHORT_ANSWER` y `OPEN_ANSWER` en el banco.
5. **Taiga:** #10909 (verificar el mapeo) queda resuelta por este cambio. Solo se actualiza si se pide explícitamente.

### Despliegue

LLM y front se despliegan en la misma ventana. Si el front nuevo corre contra el LLM viejo, los pedidos con `short_answer` fallan (y al revés).

---

## 5. Riesgos

- **Desfase de despliegue** (ver arriba).
- **Contrato compartido:** la adenda declaraba que los enums no cambiaban. Se verificó que solo el front de teóricos y el LLM usan estos nombres. Aun así, se avisa a los equipos.
- **Lectura tolerante temporal:** el mapeo de nombres viejos en el store debe retirarse cuando no queden borradores con esos valores. Anotarlo como tarea de limpieza.
