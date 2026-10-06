# ADR-024 — Aprobación de dependencias de OCR y migraciones del RAG visual (EP-09)

- **Estado:** Aceptado (2026-10-06) — el responsable de la HU visual (#3989) aprobó de forma
  explícita las dependencias nuevas de OCR y las migraciones `V69`–`V73`, tal como exige
  `AGENTS.md` §3 ("Consultar primero": dependencias y DDL). Este ADR deja la constancia exigida
  por los hallazgos **M1** y **M2** de la revisión del PR #81.
- **Fecha:** 2026-10-06
- **Origen:** PR #81 `feat(rag): visual ingestion with page classification, OCR and quality report`
  (rama `feature/ep09-consultas-figuras-material`, hoy integrada en `develop`).
- **Relación con otros ADR:** precisa el
  [ADR-023](ADR-023-proveedor-de-embeddings-rag.md) (proveedor de embeddings) y se apoya en
  [ADR-003](ADR-003-estructura-multimodulo-y-variables-de-entorno.md) (multimódulo y variables de
  entorno). No reemplaza a ninguno.

## Contexto

La ingesta visual de EP-09 incorporó OCR de páginas escaneadas y un reporte de calidad por
versión. Eso agregó dos tipos de cambios sensibles a los guardarraíles del proyecto:

**Dependencias nuevas (M1).**

| Dependencia | Versión | Por qué |
|---|---|---|
| `net.sourceforge.tess4j:tess4j` | 5.11.0 | Binding JNA de Tesseract para el OCR de escaneadas. Se excluye `logback-classic` (el servicio ya usa el logging de Spring Boot). |
| `org.apache.pdfbox:pdfbox` | 3.0.5 (forzada) | Tess4J 5.11.0 fija 3.0.1; Tika 3.2.2 necesita 3.0.5. Se fuerza la versión compatible con ambos. |
| Binario Tesseract en la imagen | `tesseract-ocr`, `tesseract-ocr-spa`, `tesseract-ocr-eng` | Requerido en runtime por Tess4J. `Tess4jOcrAdapter` degrada a "página sin texto" si falta. |

**Migraciones (M2).** DDL sobre tablas existentes:

| Migración | Cambio |
|---|---|
| `V69__rag_visual_ingestion.sql` | Crea `rag_pages` (tipo y ruta por página); no toca tablas existentes. |
| `V70__rag_ingestion_quality_reports.sql` | Crea `rag_quality_reports` (reporte de calidad por versión). |
| `V71__rag_ingestion_job_failed_state.sql` | `DROP`/`ADD CONSTRAINT` del `CHECK` de estado para admitir `FAILED`. |
| `V72__rag_pages_course_cohort_id.sql` | `ADD COLUMN course_cohort_id`, `UPDATE`, `SET NOT NULL` e índice en `rag_pages`. |
| `V73__rag_documents_retired_at.sql` | `ADD COLUMN retired_at` en `rag_documents`. |

## Decisión

Se **aprueban** las dependencias y el binario de la tabla M1, y las migraciones `V69`–`V73` de la
tabla M2. La aprobación la dio el responsable de la HU #3989 en la revisión del PR #81; este
documento la deja versionada en el repositorio para que el merge no dependa de la descripción de
un PR efímero.

## Consecuencias

- La constancia de aprobación vive **en este ADR**, no como comentario dentro de los `.sql`:
  tocar un archivo de migración ya aplicado cambia su checksum de Flyway y rompería la validación
  en entornos que ya corrieron `V69`–`V73`.
- La imagen de runtime debe incluir Tesseract y el idioma `spa` (además de `eng`). Sin él, el OCR
  es opcional y la ingesta continúa sin texto en las escaneadas (solo WARN).
- El pin de PDFBox a 3.0.5 debe sostenerse mientras convivan Tess4J 5.11.0 y Tika 3.2.2.
- Las migraciones quedan congeladas como `V69`–`V73`; `develop` estaba en `V68` y ningún otro PR
  abierto reclamaba esos números al momento de la aprobación.
- Revertir cualquiera de estas piezas (por ejemplo `V73`) reintroduce la distinción perdida entre
  un material retirado y una versión reemplazada por Shadow Indexing, que `activate()` rechaza.

## Evidencia

- `app/pom.xml` — Tess4J 5.11.0 y PDFBox 3.0.5 forzado.
- `Dockerfile` — `tesseract-ocr`, `tesseract-ocr-spa`, `tesseract-ocr-eng`.
- `app/src/main/resources/db/migration/V69`–`V73`.
