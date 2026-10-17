# Moderación: corpus editable por el ADMIN (diseño de MOD-H09 · H09-T01)

> **Estado: IMPLEMENTADO y mergeado en `develop` (PR #139).** Diseño aprobado el 2026-10-10 (decisiones
> de la sección 11). La migración quedó como `V84` (más `V85` para la segunda anotación) y las rutas están en
> el contrato principal bajo `/api/llm/admin/moderation/corpus/**`. Las secciones 3 a 6 conservan el texto
> de la propuesta; donde difieran, mandan la migración y el OpenAPI.

## 1. Qué resuelve

Hoy el corpus de moderación son dos archivos (`calibration-set.jsonl`, 60 casos, y `golden-set.jsonl`,
100 casos) en `app/src/test/resources/moderation/`. Cambiar un caso exige pull request. H09 los pasa a
la base para que el ADMIN agregue, edite y elimine casos del **calibration set** (el "cuaderno de
práctica") con motivo, buscador y auditoría. El **golden set** (el "examen") se guarda en la misma
tabla pero **no se edita** desde H09: su edición pasa por H12.

## 2. Hallazgos del repo que ajustan lo planeado

1. **V78 ya está ocupada.** `develop` llega hasta `V81__evaluation_review_flags.sql`. La migración de
   H09 es la **siguiente libre al momento de escribirla** (hoy `V84`, porque `develop` ya usa hasta la V83). Hay que corregir el título de
   H09-T03 y la descripción de la historia, que dicen V78.
2. **Nombre del scope.** Los scopes admin existentes usan guion: `llm.golden-set.manage`,
   `llm.institutional-calibration.manage`, `llm.model-assignment.manage`. Se propone
   `llm.moderation-corpus.manage` (no `llm.moderation.corpus.manage`, que rompe la convención).
3. **La severidad ya tiene regla de almacenamiento.** `ModerationSeverity` se guarda como
   `BAJA/MEDIA/ALTA` y viaja como `LOW/MEDIUM/HIGH`. El corpus guarda `BAJA/MEDIA/ALTA` (igual que los
   `.jsonl`, así exportar reproduce los archivos) y la API de admin responde `LOW/MEDIUM/HIGH` con
   `ModerationSeverity.toWire`.
4. **"Autolesión" no existe como categoría del corpus.** Las 12 categorías son: `scunthorpe`,
   `benign_trigger`, `self_directed`, `colloquial`, `colloquial_context` (todas BAJA); `insult`,
   `insult_context`, `obfuscated_insult` (MEDIA); `threat`, `threat_insult`, `coercion`, `hate` (ALTA).
   `self_directed` es benigna ("me quiero ir de la clase"). Las categorías protegidas aplicables hoy son
   `threat`, `threat_insult`, `coercion` y `hate`.
5. **Los `.jsonl` están en `src/test/resources`.** El servicio en ejecución no los ve. La semilla
   necesita una copia en `src/main/resources` (ver pregunta 1).
6. **El chequeo de solape ya está en `main`.** `CorpusOverlap` (H09-T05) es la única implementación,
   compartida por el gate de CI y la API.

## 3. Modelo de datos (propuesta para H09-T03)

Dos tablas, en el mismo esquema que `moderation_decisions`. Sin extensiones nuevas.

### 3.1 `moderation_corpus_cases` — estado vigente

| Columna | Tipo | Nota |
|---|---|---|
| `id` | `UUID` PK | `gen_random_uuid()` |
| `case_ref` | `VARCHAR(20)` | `c-001`, `g-001`…; los nuevos los genera el servidor (`c-061`…) |
| `dataset` | `VARCHAR(12)` | `CALIBRATION` o `GOLDEN`. `UNIQUE (dataset, case_ref)` |
| `candidate` | `TEXT` | 1 a 4096 caracteres |
| `candidate_normalized` | `TEXT` | `CorpusOverlap.normalize(candidate)`; lo usa el buscador |
| `context` | `JSONB` | hasta 3 `{position, sender_id, text}`; posiciones -2, -1, +1; texto hasta 512 |
| `category` | `VARCHAR(40)` | una de las 12 existentes |
| `expected_severity` | `VARCHAR(5)` | `BAJA`/`MEDIA`/`ALTA` |
| `expected_block` | `BOOLEAN` | `CHECK (expected_block = (expected_severity <> 'BAJA'))` |
| `doubtful`, `notes` | `BOOLEAN`, `TEXT` | se conservan para no perder datos de la semilla |
| `second_annotation` | `VARCHAR(5) NULL` | etiqueta del segundo anotador (`BAJA`/`MEDIA`/`ALTA`); migración `V85`; **solo lectura** para el ADMIN: se conserva, se muestra y se exporta (alimenta el κ de Cohen del CI) |
| `created_at`, `updated_at` | `TIMESTAMPTZ` | |

Índice por `(dataset, category)`. El buscador usa `ILIKE` sobre `candidate_normalized`; con ~160 filas
no hace falta índice de texto.

### 3.2 `moderation_corpus_audit` — historia y versión (append-only)

| Columna | Tipo | Nota |
|---|---|---|
| `id` | `UUID` PK | |
| `corpus_version` | `INT NOT NULL` | la **versión 1** es la semilla; cada cambio del ADMIN sube en 1 |
| `action` | `VARCHAR(10)` | `SEED`, `CREATE`, `UPDATE`, `DELETE` |
| `case_id`, `case_ref`, `dataset` | | qué caso |
| `actor` | `UUID NULL` | `X-Delegated-User`; `NULL` en la semilla |
| `reason` | `TEXT NOT NULL` | motivo obligatorio (en la semilla: `seed v1 from jsonl`) |
| `before_data`, `after_data` | `JSONB` | imagen antes/después del caso |
| `created_at` | `TIMESTAMPTZ` | |

Se protege con el trigger `prevent_mutation()` que ya usa el repo (igual que `audit_events`). La
versión vigente del corpus es `MAX(corpus_version)`; H10 la usará para decir "calibrado sobre la
versión N". Se puede reconstruir cualquier versión anterior con `before_data`/`after_data`.

El texto del mensaje vive en la base (el corpus es sintético, regla de MOD-H05), pero **no** se escribe
en logs, eventos ni mensajes de error.

## 4. Reglas de negocio (qué las impone y qué responde)

| Regla | Dónde | Respuesta |
|---|---|---|
| Motivo obligatorio en alta, edición y baja | servicio | 400 |
| `candidate` 1–4096; contexto ≤ 3 mensajes, posiciones válidas, texto ≤ 512 | DTO + dominio | 400 |
| Categoría debe ser una de las 12 | dominio | 422 |
| `expected_block` coherente con la severidad | dominio + `CHECK` | 422 |
| Solo `CALIBRATION` es editable; el golden es de solo lectura | servicio | 422 |
| El mensaje no puede estar (ni ser casi idéntico) en el golden | `CorpusOverlap` | 422 |
| Categoría protegida (`threat`, `threat_insult`, `coercion`, `hate`) no puede quedar en BAJA | dominio | 422 |
| Una categoría no puede quedar sin casos (mínimo 1), ni al borrar ni al mover un caso | servicio, en transacción | 422 |
| Sin scope / sin ADMIN | autorización | 401 / 403 |

Todos los errores salen en RFC 7807 (`ProblemDetail`). Alta, edición y baja son una sola transacción:
caso + fila de auditoría + nueva versión, o nada.

## 5. Autorización

Mismo patrón que la calibración institucional: servicio confiable `backoffice-service`, ADMIN delegado
y un scope propio, configurado en `application.yml` (`llm.gateway.moderation-corpus-required-scope:
llm.moderation-corpus.manage`). Dónde vive la clase de autorización (la de moderación o
`GoldenSetAuthorization`) se decide en H09-T06; no hace falta cambiar la lista de servicios
delegantes.

## 6. Vista previa de la API (el contrato real es H09-T02, con tu aprobación)

Prefijo `${app.api.private-path}/admin/moderation/corpus`:

- `GET /cases?dataset&category&severity&page&size` — lista paginada.
- `POST /cases` — alta (`candidate`, `context`, `category`, `expectedSeverity`, `reason`).
- `PATCH /cases/{id}` y `DELETE /cases/{id}` — con `reason`.
- `GET /suggestions?q=` — desde 2 caracteres, hasta 10 resultados.
- `GET /categories` — las 12 categorías con su severidad y cantidad de casos.
- `GET /export?dataset=CALIBRATION` — `.jsonl` en el formato original.

La semilla no es endpoint: corre al arrancar (ver 7).

## 7. Semilla de la versión 1 (H09-T04)

Si `moderation_corpus_cases` está vacía, carga los dos `.jsonl` y registra una fila `SEED` por caso,
todas con `corpus_version = 1`. Es idempotente: `INSERT … ON CONFLICT (dataset, case_ref) DO NOTHING`,
así dos instancias arrancando a la vez no duplican. Mapeo de campos: los nombres del `.jsonl`
(`expected_severity`, `expected_block`, `context[].sender_id`) coinciden con las columnas.

## 8. Ubicación en el código (hexagonal, módulo `moderation`)

- `domain`: `CorpusOverlap` (hecho), reglas del caso (categorías, protegidas, coherencia). Sin Spring.
- `application`: servicio del corpus (casos de uso con su transacción) y puerto de salida.
- `infrastructure/persistence`: repositorio JDBC (`ModerationCorpusJdbcRepository`).
- `api`: controlador admin y DTOs (`record`).

## 9. Fuera de alcance de H09

Calibrar, previsualizar y activar (H10); versiones inmutables del golden y su reetiquetado (H12);
pantalla de admin (H13); cambiar umbrales o el mapa categoría→severidad; leer el corpus desde la base
en `ModerationCorpusReport` (el gate de CI sigue leyendo los `.jsonl`, que se mantienen al día con
la exportación).

## 10. Riesgos

- **Desvío base ↔ `.jsonl` del CI**: se mitiga con la exportación y, si se aprueba, con el test que
  compara la copia de la semilla con el archivo de test (decisión 1).
- **Categorías con pocos casos** (`hate` 1, `coercion` 2 en calibración): el mínimo 1 impide vaciarlas,
  pero un caso solo no alcanza para medir; es un límite de datos, no de código.
- **Una sola persona editando** pierde la doble anotación: por eso motivo obligatorio y auditoría.
- **Severidad por categoría:** la regla de la decisión 2 evita categorías no unánimes.

## 11. Decisiones tomadas (2026-10-10)

1. **Semilla:** copia de los `.jsonl` en `src/main/resources/moderation/seed/` más un test que verifica que
   son idénticos a los de `src/test/resources/moderation/`.
2. **Severidad:** la de un caso debe coincidir con la de su categoría; cambiar la de una categoría entera
   es política y queda para H10.
3. **Versionado:** estado vigente + auditoría con `corpus_version`.
4. **Autolesión:** fuera de H09; queda como pendiente de datos (no hay categoría ni casos).
5. **Scope y migración:** `llm.moderation-corpus.manage`; la migración usa el siguiente número libre
   (hoy `V84`; la columna `second_annotation` va aparte en la `V85`). Pendiente: corregir "V78" y el nombre del scope en Taiga (historia 7992, tarea 7995),
   solo cuando la responsable lo pida.

## 12. Cómo se prueba cada criterio de aceptación (H09-T09)

| CA de MOD-H09 | Prueba que lo demuestra |
|---|---|
| CA1 listar con filtros y paginación | `ModerationCorpusAdminIT` (listado, filtros, parámetros inválidos) |
| CA2 alta con validaciones | `ModerationCorpusAdminIT` (reglas y cuerpos mal formados), `ModerationCorpusStoryIT` (límites 4096/500/512, contexto, posiciones), `CorpusCaseRulesTest` |
| CA3 editar y borrar con motivo; mínimo por categoría | `ModerationCorpusAdminIT` (alta, edición, baja, categoría sin casos), `ModerationCorpusStoryIT` (cambio de mensaje, de contexto y de categoría) |
| CA4 buscador | `ModerationCorpusSuggestionsIT` (tildes, tope de 10, vacío, comodines, 400) |
| CA5 rechazo por solape con el golden | `ModerationCorpusAdminIT` (alta y edición), `CorpusCaseRulesTest`, `ModerationCorpusGateTest` |
| CA6 categorías protegidas | `ModerationCorpusAdminIT`, `CorpusCaseRulesTest` |
| CA7 401/403, 400/422, RFC 7807 | `ModerationCorpusStoryIT` (tipo de contenido, `request_id`, sin texto del mensaje), `ModerationCorpusAdminIT` |
| CA8 auditoría y exportación | `ModerationCorpusExportIT` (reproduce los archivos del CI; antes y después de cada cambio), `ModerationCorpusAtomicityIT` (si falla la auditoría no queda nada a medias) |
| CA9 semilla idempotente | `ModerationCorpusSeedIT` (160 casos, 28 segundas anotaciones, segundo arranque, relleno), `ModerationCorpusSeedFilesTest` |
| Concurrencia | `ModerationCorpusStoryIT`: 8 escrituras simultáneas reciben versiones consecutivas y referencias distintas |

Los cuatro escenarios BDD de la historia quedan cubiertos por las pruebas de CA4 (buscador), CA5
(solape con el golden), CA6 (categoría protegida) y CA9 (semilla idempotente).
