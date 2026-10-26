# Embeddings del RAG: el equipo adopta ONNX local como default

Fecha: 2026-10-13. Épica G03 — RAG y consulta de material (EP-09).

> **Aviso de numeración:** se refiere al `ADR-025` de la carpeta `adr/` (doble implementación de RAG),
> no al `ADR-025` del registro narrado (apelación). Ver
> [`2026-10-13-numeracion-adr-colision.md`](2026-10-13-numeracion-adr-colision.md).

## Qué se decidió

El equipo **adopta `provider-onnx-local`** (`multilingual-e5-base`, 768 dims, en proceso) como
**proveedor de embeddings del RAG por defecto**. Es la Opción A de
[ADR-023](../00-gobierno-y-evolucion/adr/ADR-023-proveedor-de-embeddings-rag.md) y **confirma el
alcance** que [ADR-025](../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md)
había dejado `(a medir)`.

## Evidencia: qué hay y qué falta

- **Decisión del equipo:** ONNX local como default.
- **Recursos en el pod:** la prueba la realizó **Facundo Soria** y **NO está documentada en el repo**.
  Por eso este registro **no cita cifras del pod**: la adopción queda como **decisión** y la medición
  como **pendiente de formalizar** (ADR-025 `Pendientes` #3).
- **Datos que sí existen** (host de desarrollo, 2026-10-10, spike `04` §10.7.11): footprint
  **~0,21–0,62 GiB** marginales según el modelo int8 y **~14–35 ms de CPU por consulta**.

## Consecuencias

- **ADR-006** ("embeddings locales, no por API") **recobra vigencia**.
- **ADR-026** (Gemini por M1) queda como **medida transitoria a revertir**: reasignar
  `function_model_config.embedding` a `onnx-local`, **reindexar** el material ya vectorizado con
  Gemini y sacar a Google del Anexo A.
- `vector(768)` se conserva **sin migración**.

## Pendiente

- **Formalizar** la medición de recursos en el pod (reporte con fuente) para que el ADR-025 pueda
  citarla y cerrar su `Pendientes` #3.
