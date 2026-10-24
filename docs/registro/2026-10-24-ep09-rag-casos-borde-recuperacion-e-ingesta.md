# RAG: casos borde de recuperación e ingesta — segunda ronda (2026-10-24)

**Fecha:** 2026-10-24 · **Rama:** `fix/ep09-rag-casos-borde` · **Contratos:** sin cambios
(OpenAPI/AsyncAPI idénticos) · **Migración:** ninguna

---

## 1. Decisión anterior y motivo del cambio

La ronda anterior ([EP-09 ingesta sin pérdida](2026-10-23-ep09-rag-resiliencia-ingesta.md)) cerró
los casos borde del proveedor en proceso (`onnx-local`): saturación recuperable, degradación del
chat a léxico y exención de presupuesto. Quedaron sin revisar los límites y las identidades del
resto del camino RAG: la caché de respuestas, el cooldown del guardarraíl, los topes de la
recuperación vectorial y varios bordes de la ingesta (archivo ilegible dentro de un repositorio,
tamaño de chunk, nombre de archivo, lote de reanudación y presupuesto de OCR).

**Motivo del cambio:** *dos alumnos del mismo curso nunca comparten una conversación, ningún borde
de tamaño rompe una invariante ni tumba material que sí se puede leer, y una configuración en el
límite no deja al servicio en un estado sin tope.*

---

## 2. Regla vigente

### Recuperación y chat

1. **Una respuesta cacheada nunca arrastra la conversación de otro alumno.** El texto y las citas
   se siguen reutilizando entre alumnos del mismo curso y las mismas fuentes (#679, 0 tokens), pero
   la conversación es siempre la del alumno que consulta: el intercambio se registra en la suya y la
   respuesta devuelve su `conversacionId`. Antes, un hit devolvía la conversación del primero que
   preguntó y el seguimiento del segundo fallaba en la validación de propiedad.
2. **El cooldown anti-flood no crece sin límite.** Antes de evaluar la sesión se descartan las
   marcas más viejas que la ventana de `COOLDOWN_MS`; el mapa queda acotado a las sesiones activas
   en esa ventana y no acumula una entrada por alumno de por vida.
3. **`topK` no positivo devuelve vacío en las dos recuperaciones.** `PgVectorStoreAdapter` replica
   el guardarraíl que ya tenía `PgLexicalIndexAdapter` (`topK <= 0` → lista vacía) en vez de enviar
   un `LIMIT` negativo a PostgreSQL. La búsqueda vectorial y la léxica responden igual ante la
   misma configuración inválida.

### Ingesta

4. **Un archivo ilegible no tumba el repositorio.** `GitHubRepositoryExtractionAdapter` excluye el
   archivo y lo reporta `UNREADABLE_FILE` tanto ante `IOException` como ante
   `InvalidDocumentSourceException` (PDF cifrado, tipo no permitido, límite del extractor). El
   resto del snapshot se indexa igual.
5. **Un chunk nunca supera `chunkSize`.** El corte en un límite natural (párrafo, oración, salto de
   línea, espacio) no puede extender el fragmento más allá de la ventana configurada: el límite se
   recorta a `end`.
6. **El nombre del archivo se acota antes de pagar embeddings.** La subida sincrónica trunca el
   nombre a los 255 caracteres de la columna con el mismo criterio que la ingesta asíncrona
   (`RagMaterialIndexer`), y lo hace antes de calcular el hash de idempotencia y de vectorizar. Sin
   esto, un nombre largo producía un 500 al persistir, después de haber pagado el proveedor.
7. **Un lote de reanudación de 0 o negativo no rompe el cursor.** El worker diferido normaliza
   `batch-size` a un mínimo de 1 y no avanza el cursor cuando la página viene vacía.
8. **Un presupuesto de OCR agotado no se traduce en "sin tope".** `remainingOcrBudget` devuelve al
   menos 1 ns cuando el cálculo cruza a cero entre la comprobación y el uso; `OcrBudget` sigue
   interpretando `null` o `ZERO` explícito como "sin tope", pero ese valor ya no es alcanzable por
   agotamiento.

---

## 3. Implementación por componente

- **`RagChatService`:** un hit de caché pasa por `fromCache`, que resuelve (o crea) la conversación
  del alumno que consulta y persiste allí el intercambio antes de responder. La clave de caché
  (`docKey`) no cambia: sigue siendo cohorte + fuentes autorizadas.
- **`RagQueryGuardrail`:** poda de `lastRequestTimes` por ventana de cooldown antes de leer la
  sesión, con coste proporcional a las sesiones activas.
- **`PgVectorStoreAdapter`:** guardarraíl `topK <= 0` junto a los de cohorte, documentos y vector.
- **`GitHubRepositoryExtractionAdapter`:** `decodeIfReadable` captura también
  `InvalidDocumentSourceException`, que es el fallo real del extractor de producción.
- **`TextChunker`:** el límite natural se recorta a `end` en el punto de uso.
- **`RagIngestionService`:** trunca el nombre en `upload`, antes de `doUpload`; el recorte vive en
  `RagMaterialIndexer.truncateFileName`, compartido por los dos caminos.
- **`RagDeferredIngestionResumeWorker`:** `batchSize` acotado a `>= 1` en los dos constructores y
  guarda de página vacía en el avance del cursor.
- **`RagVisualIndexer`:** `remainingOcrBudget` devuelve un mínimo positivo en vez de `ZERO`.

---

## 4. Fuera de alcance (decisiones registradas)

Se detectaron y **no** se tocan en esta tarea, porque exigen una decisión de contrato o de
producto, o una migración Flyway que esta tarea no autoriza:

- **El `language` del material VIDEO no se persiste.** `rag_ingestion_jobs` no tiene columna
  `language`; el worker pide el transcript sin idioma y el proveedor elige la primera pista manual.
  Requiere migración. El evento y el worker quedan como están.
- **Material indexado con cero fragmentos se reporta `SUCCEEDED` con `chunk_count = 0`**, el mismo
  valor que usa el diferimiento por falta de IA como "no indexado". Distinguirlos necesita un
  campo o un código nuevo en el contrato de eventos con Tema 02.
- **Los límites de tamaño no coinciden:** 20 MiB en el contrato y en la descarga prefirmada,
  25 MiB en el validador de subida. Unificar el número es una decisión de producto.
- **Los fallos de repositorio 4xx se reportan como `OBJECT_ACCESS_DENIED` / `OBJECT_NOT_FOUND`**
  (códigos de almacenamiento) aunque el motivo sea árbol truncado o repositorio demasiado grande.
  Cambiar el mapeo altera códigos del contrato de fallos.
- **El reindexado descarta en silencio embeddings con modelo distinto del esperado** o resultados
  de menos elementos que textos; la fila se libera y se vuelve a reclamar. Hoy solo queda el log
  agregado; un diagnóstico por fragmento necesita métrica o tabla nuevas.

---

## 5. Evidencia de prueba

Casos nuevos o ampliados (JUnit 5, sin dependencias nuevas, sin cambios de contrato):

| Clase | Cubre |
|---|---|
| `RagChatServiceBranchesTest` | Un hit de caché reutiliza el texto pero deja a cada alumno en su conversación (R1) |
| `RagQueryGuardrailTest` | La poda de sesiones vencidas deja el mapa acotado (R2) |
| `PgVectorStoreAdapterTest` | `topK` 0 y negativo devuelven vacío sin consultar (R3) |
| `GitHubRepositoryExtractionAdapterTest` | Un binario con `InvalidDocumentSourceException` se excluye y el resto se indexa (R4) |
| `TextChunkerTest` | Un límite natural en el borde exacto no excede `chunkSize` (R5) |
| `RagIngestionServiceTest` | Un nombre de 300 caracteres llega truncado a 255 al documento (R6) |
| `RagDeferredIngestionResumeWorkerTest` | `batch-size` 0 no rompe el cursor (R7) |
| `RagVisualIndexerTest` | El presupuesto restante agotado nunca es "sin tope" (R8) |

---

## 6. Documentos relacionados

- [RAG: ingesta sin pérdida ante fallas recuperables (2026-10-23)](2026-10-23-ep09-rag-resiliencia-ingesta.md)
- [RAG sin IA con embeddings en proceso (2026-10-22)](2026-10-22-rag-sin-ia-embeddings-locales.md)
- [G03 — Curso sin IA = cero LLM (2026-10-20)](2026-10-20-g03-curso-sin-ia-sin-llm.md)
