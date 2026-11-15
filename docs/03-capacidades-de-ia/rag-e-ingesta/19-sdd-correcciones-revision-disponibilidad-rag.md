# SDD — Correcciones de la revisión de la disponibilidad del RAG por eventos

> **Estado:** propuesto · **Fecha:** 2026-11-15 · **Servicio:** `llm-service` (Tema 07)
> **Corrige:** [`18-sdd-disponibilidad-rag-por-eventos.md`](18-sdd-disponibilidad-rag-por-eventos.md)
> **Rama:** `fix/disponibilidad-rag-eventos` (mismo PR; nada de esto se publicó todavía)
> **Regla:** sin DDL nuevo, sin migración, sin cambio de OpenAPI/AsyncAPI. El push lo hace una persona.

## 1. Origen

Revisión del árbol de trabajo contra `origin/develop` (merge-base `48c49dd1f`). Sin bloqueantes.
Este SDD resuelve las observaciones IMPORTANTES y MENORES y responde las dudas abiertas.

## 2. Respuestas a las dudas del autor

| # | Duda | Respuesta / propuesta |
|---|---|---|
| 1 | ¿El evaluador de respuestas abiertas y el benchmark pierden el material de secciones cerradas? | **Sí, los dos** (regla del autor: ningún servicio usa material no disponible). Ver D1, D2 y el hueco D2-bis. |
| 2 | ¿Qué `changed_at` manda el reenvío de Cursos? | **Verificado en `tpi-course` `origin/develop`** (`SectionAvailabilityReplayService.replayCondition`): usa `lastUpdatedDatetime` de la condición (el original); solo si es nulo usa `Instant.now()`. **Nunca reenvía ventanas vacías**, o sea no reemite bajas. Ver D3. |
| 3 | Aprobación de V259 y del cambio AsyncAPI | Consta solo en el SDD 18 (cabecera). **Acción: el autor la confirma por escrito** (comentario en el PR o mensaje del equipo) antes de abrir el PR. Este SDD no agrega migraciones ni cambios de contrato. |
| 4 | Rama 8 commits detrás de `develop` | Sin archivos en común y `V259` sigue libre (última en `develop`: `V258`). Ver §6 para el orden. |
| 5 | ¿Commit encima de `4f182b8c8` o reescribirlo? | **Commit nuevo encima.** Ese commit existe en `origin/fix/disponibilidad-rag-eventos`; reescribirlo exige force-push, que además de estar vedado a los agentes obliga a quien lo haya bajado a rehacer su rama. El SDD 18 §12 ya avisa del checksum de `V259`. Se pierde algo de limpieza de historial, a cambio de no forzar nada. |

## 3. Decisiones y cambios

### Principio rector (confirmado por el autor, 2026-11-15)

Si un material deja de estar disponible, **ningún servicio ni función de `llm-service` puede usarlo**, al menos
hasta que se extienda su disponibilidad. Sin excepciones por rol ni por función. Lo único que se conserva es
la **administración** del material (listarlo, verlo, retirarlo), que no lo usa para generar nada.

### D1 — Evaluador de respuestas abiertas: dentro de la regla

`RagStatementMaterialSearch.java:84` ya queda cubierto por el filtro de `findActiveByCourse`. No hay cambio de
consulta ni alternativa sin filtro (se descarta D1-bis).

- **Prueba nueva:** unitaria de `RagStatementMaterialSearch` con el puerto devolviendo vacío → `List.of()`.
- **Efecto a documentar:** una corrección fuera de ventana sale `NO_SUPPORT` sin respaldo, como pide la regla.
  Anotarlo en SDD 18 §4.

### D2 — Benchmark: dentro de la regla; se corrige solo el mensaje

`RagBenchmarkService.java:245` queda filtrado. Lo que falla es el texto de `NoActiveDocumentsException`
("no tiene documentos activos"), que engaña cuando el material existe pero está cerrado.

- **Cambio:** "La cohorte no tiene documentos activos disponibles (revisar la ventana de disponibilidad de sus
  secciones)". Antes, `grep` para confirmar que ningún test ni cliente compara el texto exacto.
- **Prueba:** el mensaje.

### D2-bis — Endpoints de análisis de imágenes del PDF (corregido tras el análisis del 2026-11-15)

`GET /rag/documents/{id}/images` y `POST /rag/documents/{id}/images/{imageIndex}/decode` (`RagController.java:340,356`)
leen los bytes del PDF sin filtro de ventana. **Corrección a una afirmación previa:** `decode` NO envía nada a un
modelo; `PdfDiagramDetectionAdapter` es determinístico (PDFBox, sin IA, sin AI Gateway). Lo que sí hacen:
`images` devuelve las imágenes del PDF en base64 y `decode` devuelve una descripción estructurada del diagrama
de una página. Ambos sirven al docente para revisar diagramas antes de `POST /documents/{id}/diagrams`.

- **Consumo:** ningún cliente conocido. `2026-PIV-TPI-FE` (rama `feature/help-center-manual-sections`) no los
  referencia; ningún otro repo local (`tpi-api-gateway`, `tpi-users`, `tpi-course`, `tpi-roadmap`) tampoco. Solo
  figuran en el contrato OpenAPI, la cobertura de contratos y tests. Falta mirar otras ramas del FE y el monolito
  compartido si vive aparte.
- **El pipeline de ingesta** (`RagVisualIndexer`, `DiagramSignalEnricher`) usa el mismo detector sin pasar por HTTP.
- **Riesgo real:** bajo. Sin IA ni consumidor, no es "uso" por un servicio, pero expone el contenido del PDF de un
  material cerrado a un docente con permiso `llm.rag.read`. Es el mismo permiso que ya ve ese material en la
  administración, que la regla conserva.
- **Propuesta:** **no cortar ahora.** Si luego se quiere, `409 LLM_RAG_DOCUMENT_NOT_AVAILABLE` es un cambio
  aditivo de contrato (Ask First). Alternativa mejor si nadie los usa: proponer su baja en un SDD aparte.

### D3 — Baja de ventana: tombstone en vez de `DELETE`

**Problema (confirmado).** `MaterialSectionRepository.java:152-154,187-191` borra la fila cuando ambos extremos
son nulos. Un evento más viejo que llegue después encuentra la tabla vacía y se aplica: la ventana vuelve.
Con el reenvío de Cursos usando el timestamp **original** de la condición, ese orden es posible:
`replay(t=10)` llega después de `baja(t=20)` → resucita una ventana que el docente quitó.

**Cambio.** Una baja deja de borrar: hace el mismo `UPSERT_AVAILABILITY` con `available_from = NULL`,
`available_until = NULL`. `changed_at` se conserva y sigue descartando eventos viejos.

- `saveAvailability` queda con una sola rama (se elimina `DELETE_AVAILABILITY` y el `if (isUnbounded())`).
- **Sin migración:** `available_from`/`available_until` ya son nulos-permitidos (V259).
- **Filtro:** una fila con ambos extremos nulos ya es "abierta"
  (`now() < null` y `now() >= null` dan `NULL`, o sea el `exists` no la cuenta). `SectionAvailabilityFilter`
  no cambia. Se agrega un test que lo prueba contra Postgres.
- **Retorno:** `true` si cambió lo guardado. Una baja sobre una sección sin fila **inserta** la fila-tombstone
  (devuelve `true`): es correcto, protege contra un evento viejo posterior. Una baja repetida con el mismo
  `changed_at` devuelve `false`.
- **Costo:** una fila por sección que alguna vez tuvo ventana. Despreciable (clave `(cohorte, sección)`).
- **Cambios de prueba:** `SectionAvailabilityIT.removingAWindowDeletesItsRowOnlyWithANewerChange` pasa a
  `removingAWindowLeavesATombstoneThatRejectsOlderEvents`: tras la baja, `count == 1` con ambos extremos nulos, y
  un evento con `changed_at` anterior devuelve `false` y no reabre la ventana. Se ajustan
  `theMaterialReopensWhenTheWindowChanges…` (lee `count` de filas, no el contenido).
- **Docs:** SDD 18 §4 ("borra la fila") y §12 ("Limitación conocida") se corrigen; AsyncAPI y `V259`
  (comentario "sin fila = sin restricción") agregan "o fila con ambos extremos nulos". El cambio del comentario de
  `V259` altera el checksum de Flyway: **se hace solo si `V259` no fue aplicada en ningún entorno compartido**
  (hoy solo existe en la rama). Confirmarlo; si hay duda, no se toca el SQL y el comentario va solo al SDD.

### D4 — Rendimiento del filtro (duda: sin medir)

- **Medición previa obligatoria** (no se cambia código antes): `EXPLAIN (ANALYZE, BUFFERS)` de
  `PgVectorStoreAdapter.searchTopK` con el flag encendido, sobre una cohorte con ≥ 50 documentos y ≥ 20 000
  chunks, comparado con el flag apagado. Se corre en el IT de Testcontainers con datos sembrados o contra una
  copia local; el resultado se pega en el PR.
- **Umbral:** si la latencia de la búsqueda sube más de 20 % o aparece un `SubPlan` ejecutado por cada chunk,
  se aplica D4-bis.
- **D4-bis (solo si se supera el umbral):** calcular los documentos cerrados **una vez** por consulta
  (`MaterialSectionRepository.closedByWindow(cohorte)`) y restarlos de la lista `document_id in (…)` que los
  adaptadores ya reciben. El predicado correlacionado desaparece de las consultas por chunk. Es más código y
  una consulta extra, por eso queda condicionado a la medición.
- **Sin medición no se encienden los flags en el servidor.** Se agrega a la nota operativa de
  `compose.server.yaml`.

### D5 — Menores

| Archivo | Cambio |
|---|---|
| `compose.yaml:84` | Comentario: "Excluye de todas las lecturas del RAG el material de secciones fuera de su ventana", igual a `compose.server.yaml`. |
| `08-alcance-por-unidad-del-tutor.md` (sección nueva) | Encabezar la primera tabla con "Camino HTTP (PR #450)" y la segunda con "Corte por eventos"; la fila del generador y "fail-closed" aplican solo a la primera. |
| `RagPageRepository.findByDocument` | **Mantener el filtro** (defensa) y anotar en el javadoc "sin llamadores productivos hoy". Sacarlo cambia un método público sin necesidad. |
| Constructores "sin corte" (5 adaptadores) | **Diferido.** Migrar los tests a `SectionAvailabilityFilter.disabled()` y dejar un solo constructor toca ~15 archivos de prueba ajenos al alcance; se reporta como deuda en el PR, no se hace acá. |
| `SectionAvailabilityFilterTest` | Sin cambio (el IT cubre el comportamiento). |
| `SectionAvailabilityRecorder` | Los motivos de dead-letter incluyen el campo que falló. `MISSING_FIELDS`/`INVALID_WINDOW` se mantienen como prefijo y se les concatena el campo (`… [campo=section_id]`). Los tests que usan `eq(MISSING_FIELDS)` pasan a `startsWith`. Nunca se incluye el valor, solo el nombre del campo. |
| Javadoc de `CourseMaterialListener` | Restituir "Corre en una transacción" y "Valida el envelope". |

## 4. Fuera de alcance

- **Alcance de la regla (confirmado por el autor):** la disponibilidad rige solo para el material teórico que llega
  por Kafka (`COURSE_MATERIAL_PUBLISHED`, con sección de Cursos). Quedan fuera los manuales del Centro de Ayuda
  (tablas `help_manual*`, otro adaptador, sin filtro) y lo subido directo por `POST /rag/documents`, que no tiene
  sección y el filtro trata como abierto. No se verificó si esa subida directa sigue en uso.
- Paso 5 del SDD 18 (retirar fechas por HTTP): sigue diferido hasta tener el flag encendido y la carga inicial.
- D6 (divergencia de grupos `ALL`/`ANY`).
- Ventanas de nodo de Roadmap.
- Unificar constructores de adaptadores (deuda reportada).

## 5. Plan de implementación

1. D3: `MaterialSectionRepository` + IT + docs. Prueba focalizada: `./mvnw test -Dtest=…` y
   `./mvnw verify -Dit.test=SectionAvailabilityIT` (Docker disponible).
2. D1/D2: test de `RagStatementMaterialSearch`, mensaje de `NoActiveDocumentsException` y su test.
3. D5: comentarios, docs, motivos de dead-letter y sus tests.
4. D4: medición; resultado al PR; D4-bis solo si corresponde.
5. Actualizar SDD 18 §4, §12 y esta referencia.
6. Commit nuevo (D5 de §2) con Conventional Commits, sin coautoría de IA (regla del repo).

## 6. Orden de integración y gate

1. Commitear el árbol actual y estos cambios por separado (`feat` y `fix`).
2. `git fetch` y merge de `origin/develop` (PR #504): sin conflictos esperados.
3. Reconfirmar que `V259` sigue libre y volver a correr `ByokMigrationUpgradeIT`, `CreditMarketChannelIT`,
   `GatewayEconomicUpgradeIT`.
4. Gate de `AGENTS.md` §6.D: `git diff --check`, `./mvnw clean compile`, `./mvnw verify`,
   `./mvnw jacoco:report` (≥ 90 % por clase tocada).
5. Carpeta ajena `docs/03-capacidades-de-ia/skills/` **fuera del commit**.

## 7. Criterios de aceptación

- Una baja seguida de un evento más viejo deja la sección sin ventana (test IT).
- Con el flag encendido, un benchmark o corrección sobre secciones cerradas termina con el mensaje claro y sin 500.
- Ningún camino que entregue material a un modelo o a un alumno queda sin cortar.
- Medición del filtro adjunta al PR, con decisión explícita sobre D4-bis.
- Checkstyle, PMD y cobertura sin tocar reglas ni umbrales.

## 8. Pendientes que requieren confirmación humana

1. Aprobación escrita de `V259` y del cambio AsyncAPI (duda 3).
2. Si algún cliente usa `images`/`decode` (D2-bis) y si se cortan o se dan de baja.
3. Si `V259` ya se aplicó en algún entorno compartido (decide si se edita su comentario).
