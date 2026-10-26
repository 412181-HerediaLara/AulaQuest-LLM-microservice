# Ingesta visual: diagramas, tablas y OCR

- **Estado:** 🟢 Implementado (HU #3989).
- **Código:** `application/service/RagVisualIndexer`,
  `infrastructure/rag/{PdfBoxTableExtractionAdapter,Tess4jOcrAdapter,PdfPageSignalExtractor}`,
  `domain/rag/{PageClassifier,PageType,RagPage}`, `adapter/out/persistence/RagPageRepository`,
  `infrastructure/rag/LocalObjectStorageAdapter`.
- **Dependencias:** Tess4J 5.11.0 + Tesseract y PDFBox 3.0.5 forzado.
  Aprobadas en [`ADR-024`](../../../00-gobierno-y-evolucion/adr/ADR-024-aprobacion-dependencias-ocr-y-migraciones-rag.md).

## Qué hace

Sobre el texto extraído por Tika/PDFBox, `RagVisualIndexer` agrega chunks visuales:

1. **Diagramas** (`appendDiagramChunks`) — detección/decodificación determinística de figuras del
   PDF; cada figura decodificada entra como chunk con encabezado de cita.
2. **Tablas** (`appendTableChunks`, `PdfBoxTableExtractionAdapter`) — extracción de tablas con
   líneas y su markdown.
3. **OCR** (`appendOcrChunks`, `Tess4jOcrAdapter`) — sólo páginas clasificadas como
   `SCANNED_TEXT`, sobre el render a 300 DPI (acotado por `llm.rag.ocr.max-pixels`). Requiere
   Tesseract en la imagen; si falta, degrada a "página sin texto" sin abortar.
4. **Clasificación por página** (`PageClassifier`) — marca cada página como `TEXT`,
   `SCANNED_TEXT`, `TABLE` o `FIGURE`, con la evidencia medible en `rag_pages`.

Cada fragmento visual conserva el encabezado de cita `[Fuente: "…" | Pág. N | OCR|Tabla]` en
**todas** sus piezas; el encabezado se reserva al fragmentar para no superar el tamaño de chunk
configurado (B4).

## Topes y presupuesto

| Propiedad | Default | Uso |
|---|---|---|
| `llm.rag.max-pages` | `2000` | Rechaza el documento (422) si supera el tope; en PDF se cuenta con PDFBox **antes** del parseo completo (B3). |
| `llm.rag.max-processing-ms` | `300000` | Presupuesto de OCR por documento. |
| `llm.rag.ocr.enabled` | `false` | Interruptor del OCR. |
| `llm.rag.ocr.language` | `spa+eng` | Idiomas de Tesseract. |
| `llm.rag.ocr.data-path` | `TESSDATA_PREFIX` | Directorio tessdata con los `<lang>.traineddata`. Si falta, el OCR no invoca el nativo. |
| `llm.rag.ocr.fail-fast` | `true` | Si el OCR está habilitado y el data-path no es válido, aborta el arranque. |
| `llm.rag.ocr.max-pixels` | `25000000` | Acota el render de la página (baja el DPI si hace falta). |

**tessdata y fallo nativo (HU OCR).** Tesseract no falla con una excepción Java si no encuentra los
idiomas: hace `SIGSEGV` en `recog_all_words` y **mata la JVM** (no es atrapable). Por eso el
adaptador comprueba, antes de invocar el nativo, que el data-path exista y que cada idioma
configurado tenga su `<lang>.traineddata`: sin eso devuelve "sin texto" (y las imágenes se rechazan
con `UNSUPPORTED_MEDIA_TYPE`), y el arranque aborta con `fail-fast=true`. La imagen define
`TESSDATA_PREFIX=/usr/share/tesseract-ocr/5/tessdata`. Ver el
[runbook de OCR](runbook-ocr.md).

El presupuesto de OCR se chequea **entre** páginas y **dentro** de la página (B2): la página se
acota con el tiempo restante; al agotarse, las escaneadas restantes quedan sin texto y se registra
`OCR_BUDGET_EXHAUSTED` en el reporte de calidad (B1).

## Huecos a dejar dicho

- **S4 (seguimiento):** hoy el PDF se parsea más de una vez (Tika, PDFBox para señales, PDFBox
  para tablas y para OCR) y no se reutiliza una instancia de Tesseract. Optimizarlo queda como
  trabajo futuro.
- El corte de OCR es *best-effort*: el hilo de Tesseract puede no responder al cancelarse por
  tiempo; se omite el resultado pero el hilo nativo puede terminar por su cuenta.
- El tope de páginas para PDF cuenta el xref con PDFBox (barato pero no gratis); para ofimáticos
  no-PDF sigue aplicándose después del parseo.
