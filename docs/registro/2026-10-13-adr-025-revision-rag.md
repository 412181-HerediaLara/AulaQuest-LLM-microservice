# ADR-025 (carpeta `adr/`): sincronización con la evidencia posterior (embeddings y contrato Tema 02)

Fecha: 2026-10-13. Épica G03 — RAG y consulta de material (spike `LLM-EP09-SPIKE-01`).

> **Aviso de numeración:** este registro se refiere al **`ADR-025` de la carpeta `adr/`**
> (arquitectura de la doble implementación de RAG). No confundir con el `ADR-025` del registro
> narrado (apelación y corrección de una nota). Ver
> [`2026-10-13-numeracion-adr-colision.md`](2026-10-13-numeracion-adr-colision.md).

## Qué se hizo

Se agregó al `ADR-025` una línea de **"Alcance de esta revisión (2026-10-13)"** y se actualizaron las
secciones afectadas para reflejar evidencia **posterior** a su redacción, **sin cerrar la decisión
estructural** ni cambiar su estado (`Propuesto`, pendiente de aceptación formal).

## Qué decía antes / qué dice ahora

| Punto del ADR-025 | Antes | Ahora |
|---|---|---|
| Proveedor de embeddings (`Decisión` §2, `Pendientes` #3) | "queda `(a medir)`, no decidido"; "mientras no se mida, no se confirma ONNX" | El **barrido ya se corrió** (spike `04` §10.7.11, 2026-10-10; reportes `comparacion-embeddings-*.md`); **ADR-026** (Aceptado, 2026-10-11) habilita Gemini por M1 como **medida transitoria**; la elección **final** sigue pendiente del corpus real de cátedra (`#4000`) y del pod objetivo |
| Costo del ONNX local (`Consecuencias`) | "consume RAM/CPU del pod y ese costo no está medido" | Medición del 2026-10-10 (host de desarrollo): **~0,21–0,62 GiB marginales** según el modelo int8 y **~14–35 ms de CPU por consulta**; falta el pod objetivo |
| Dimensión (`Opciones documentadas`, `Pendientes` #7) | "elegir otra dimensión exige migración" | El barrido se corrió: los finalistas medibles por el pipeline real (e5-base, `nomic`, mpnet y Gemini `@768`) **entra en `vector(768)` sin migración**; `e5-small` (384) y `bge-m3` (1024) solo por Vía A. La dimensión sigue sin decidirse |
| Contrato con Tema 02 (`Pendientes` #12) | 4 puntos abiertos: `COURSE_ARCHIVED`, `unit`/`topic`, tope 20 vs 25 MB, `visibility` | **Resueltos 3:** `unit`/`topic` (`V97__rag_material_unit_topic.sql`, #3964), tope **20 MB** en el AsyncAPI y `COURSE_ARCHIVED` **confirmado** (#3985). **Abierto:** `visibility` |
| Referencias | Sin la medición de embeddings ni ADR-026 | Se agregó la medición (§10.7 + reportes) y **ADR-026** a "ADR relacionados" |

## Qué **no** se cerró (sigue abierto)

- El modo **SIN IA** no está implementado (`LexicalIndexPort`/`LexicalSearchPort`, migración
  `rag_chunks_lexical`, selector de modalidad y "modalidad usada" en el contrato): `Pendientes` #4–#6.
- Las opciones estructurales (`Pendientes` #9–#11) y el **plan de medición por capas** (#8) siguen
  pendientes del corpus real.
- La **aceptación formal** del ADR (`Pendientes` #1).

## Evidencia

- Medición de embeddings (2026-10-10): spike `04` §10.7.11 y reportes
  `docs/06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-*.md`
  y `via-b-*.md`.
- Decisión transitoria: `adr/ADR-026-proveedor-embeddings-rag-gemini.md` (Aceptado, 2026-10-11).
- Contrato con Tema 02: `V97__rag_material_unit_topic.sql`,
  `llm-service-courses-service-material-ingestion.asyncapi.yaml` (tope 20 MB) y
  [`2026-10-12-course-archived-payload.md`](2026-10-12-course-archived-payload.md) (#3985).

## Pendiente

- Completar las celdas `(a medir)` con el **corpus real de cátedra** (`#4000`) y con la medición en el
  **pod objetivo**, y recién ahí decidir proveedor y dimensión definitivos (ver el `ADR-025`
  `Pendientes` #2, #3 y #7).
