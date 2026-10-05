# Handoff EP-09 — HU #3989 (tareas 3990–3998)

> **Rama:** `feature/ep09-consultas-figuras-material` (sincronizada fast-forward con
> `origin/develop` @ `de41abf4`, aprobado por el dueño de la rama).
> **Fecha de auditoría:** 2026-10-05 · **Auditoría:** solo lectura sobre el diff worktree vs HEAD.
> **Decisiones del dueño de la rama:** sync con develop ✓ · preparar SQL de migración para
> aprobación (sin escribirlo) ✓ · deps Tess4J + Tabula aprobadas (no agregadas aún) ✓ ·
> **3992 diferida** ✓ · `README.md` restaurado ✓ · **sin commits** (anulado luego: este commit
> incluye el handoff) ✗.

## 1. Estado por tarea

| Tarea | Estado | Evidencia | Qué falta |
|---|---|---|---|
| **3990** Clasificador de páginas | **PARCIAL (~60%)** | `app/src/main/java/.../domain/rag/PageClassifier.java` (heurística pura, umbrales por constructor) · `PageEvidence.java` · `PageClassification.java` (tipo→ruta consistente, valida pares incoherentes) · `PageType.java` · `ExtractionRoute.java` · `infrastructure/rag/config/RagPageClassifierProperties.java` · `application.yml:200-204` (`llm.rag.page-classifier`) · bean en `application/service/RagIngestionServiceConfig.java:77-82` · tests: `PageClassifierTest` (11), `PageEvidenceTest` (5), `PageClassificationTest` (4), `RagPageClassifierPropertiesTest` (4) | ① **No registra la ruta por página**: nadie invoca `classify()` ni persiste `page_type`/`extraction_route` (cero wiring en `RagIngestionService`/`RagMaterialIndexer`). ② El enunciado pide clasificar **tabla por líneas de tabla**: `PageType.TABLE`/`DIAGRAM` son inalcanzables por la heurística (solo produce TEXT/SCANNED_TEXT/FIGURE). ③ Evidencia de aceptación (PDF mixto → cada página en su clase) no demostrada. ④ Gate `verify` no corrió. |
| **3991** OCR Tess4J | **NO HECHA** | — | `pom.xml` sin tess4j (aprobado, no agregado); sin `OcrPort`/adaptador; sin ruta OCR activada |
| **3992** Descripción multimodal | **NO HECHA** (diferida por decisión del dueño) | — | Sin puerto ni adaptador vía AI Gateway (M1); `provider-spi` solo acepta prompts de texto |
| **3993** Tablas Tabula | **NO HECHA** | — | `pom.xml` sin tabula; sin extractor; sin serialización filas/columnas |
| **3994** Bucket + `imagen_ref` | **NO HECHA** | — | SQL sin redactar (esperando aprobación); sin subida a bucket; "cero binarios en Postgres" |
| **3995** Reporte de calidad + 409 | **NO HECHA** | — | Sin reporte por versión, sin umbral, sin `ProblemDetail` 409 (precedente: handlers 409 en `ApiExceptionHandler`) |
| **3996** Reintento `failed` | **NO HECHA** | — | `RagJobState` sigue siendo `QUEUED/RUNNING/SUCCEEDED/DEAD_LETTER` (no existe estado `failed`); sin transiciones ni worker de reintento |
| **3997** Retrieval visual + citas | **NO HECHA** | — | `RagChatService` sin cita visual/tipo de página. **Base ya existente:** filtro por `course_cohort_id` en `PgVectorStoreAdapter.search()` + `findActiveByCourse()` (no tocado) |
| **3998** E2E ingesta visual | **NO HECHA** | — | Sin suite; `./mvnw verify` verde con cobertura ≥90% sin comprobar |

**Total: 0 COMPLETAS · 1 PARCIAL · 8 NO HECHAS.**

## 2. Chequeos ejecutados en la auditoría

- `git diff --check` → OK.
- Compilación + tests de las clases tocadas (desde la **raíz del reactor**) → **OK, 24 tests verdes**.
- ❌ Checkstyle / PMD / Jacoco **no corrieron**: en `app/pom.xml` el `check` está bindeado a la
  fase `verify` → **cobertura ≥90% y calidad sin verificar**.
- ⚠️ `mvnw -pl app test-compile` falla por un `provider-spi` **stale en `~/.m2`** (no es código
  roto): correr siempre desde la raíz (`mvnw test` / `mvnw verify`).
- Baseline previo: la rama estaba 8 commits atrás y **no compilaba tests**; lo arregló PR #73
  `fix/rag-tests-compilacion` en develop (motivo del fast-forward).

## 3. Cambios fuera de alcance

1. **Fast-forward a `origin/develop`** (+8 commits, `da9b4805` → `de41abf4`) — aprobado, pero
   incluye trabajo ajeno (tutor, gateway, guardrails).
2. **`README.md` restaurado** (`git restore`) — tenía un `open` accidental ajeno; revirtido con
   aprobación. Neto: sin cambios.
3. **Bean `pageClassifier` sin consumidor** (`RagIngestionServiceConfig.java:77-82`) — ningún
   componente lo inyecta todavía; es groundwork para el wiring.
4. Tests previos: **ninguno borrado ni comentado**.

## 4. Riesgos / casos sin cubrir

- **NaN/Infinity**: las validaciones son `<0 || >1`; con NaN ambas comparaciones son falsas →
  atraviesan la validación y la página clasifica como `TEXT`. Sin test.
- **`PageClassification.of(1, null)`** lanza `NPE` (el `switch` de `routeFor` se evalúa antes
  del chequeo de nulos del constructor canónico); el constructor canónico sí lanza
  `IllegalArgumentException`. Inconsistencia de comportamiento sin cubrir.
- **Sin test de wiring Spring**: `@Bean` + `@EnableConfigurationProperties` solo fallaría al
  levantar el contexto; ningún test lo cubre.
- **Sin evidencia de aceptación real**: ningún PDF de prueba recorre el clasificador (imposible
  hasta que haya wiring + persistencia de la ruta).
- **Contradicción de enunciado**: el constraint dice *"V66 es la siguiente (V65 ya está)"*, pero
  el repo **ya tiene `V66__explained_published_evaluations.sql` y
  `V67__rag_ingestion_dead_letter_payload_and_claim_index.sql`** → la siguiente libre es **V68**.
  Confirmar antes de redactar SQL.
- **Alcance 3990 vs implementación**: el enunciado exige *"caracteres por página, imágenes
  embebidas **y líneas de tabla**"*; solo cubro las dos primeras señales.
- `rag_pages` **no existe** (el plan la asumía): V66/V68 tendría que **crearla**, no alterarla.

## 5. Lo que objetaría un revisor

1. **`PageType.TABLE`/`DIAGRAM` y `ExtractionRoute.TABLE_EXTRACTION` son código muerto hoy**:
   ningún camino puede producirlos; justificar como "habilitados en 3993" o diferirlos.
2. **Desviaciones del plan a justificar en el PR**: sin `domain/model/page/` ni
   `HeuristicPageClassifierAdapter` (usé `domain/rag/` + clase final `PageClassifier`, siguiendo
   el precedente de `TextChunker`: heurística pura configurada por properties); prefijo
   `llm.rag.page-classifier` en vez de anidar en `llm.rag.chunking` (evita romper el firmado de
   `RagChunkingProperties` y sus tests existentes).
3. **Densidad textual = `chars/3000`** (`PageEvidence.FULL_PAGE_TEXT_CHARS`): constante mágica
   documentada; pedir configurable o derivarla de geometría real de PDFBox.
4. **`textDensityThreshold` no mide densidad de página** (no hay área de página en la
   evidencia): es normalización por largo de texto; riesgo de malentendido.
5. **Tensión sin resolver**: el plan saca `hasDetectedTables/Diagramas` de la firma (cumplido),
   pero entonces la heurística no puede detectar tablas, que el enunciado sí exige.
6. **Archivos nuevos en LF** en un repo apuntando a CRLF (avisos al hacer stash/merge).
7. **Gate completo pendiente** antes de declarar 3990 lista (`mvnw verify` + `jacoco:report`).

## 6. Próximos pasos sugeridos (orden)

```text
1. Correr ./mvnw verify + jacoco:report sobre este commit (gate AGENTS §6.D).
2. Redactar V66/V68 (SQL completo) y pasarla al dueño para aprobación — NO escribir el archivo sin aprobación.
3. Wiring: invocar PageClassifier por página en RagIngestionService/RagMaterialIndexer
   (avisar antes de modificar firmas públicas: la rama B instrumenta esas clases) + persistir la ruta.
4. 3991 (Tess4J) + 3993 (Tabula) con las deps aprobadas → 3994 (bucket + imagen_ref) →
   3995 (calidad/409) → 3996 (reintento/dead-letter) → 3997 (citas visuales) → 3998 (E2E).
5. 3992 queda diferida: escalar antes el cambio de contrato de provider-spi (imágenes al gateway).
```
