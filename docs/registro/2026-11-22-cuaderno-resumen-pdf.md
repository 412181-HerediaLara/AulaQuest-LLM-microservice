# Cuaderno: plan del resumen y resumen en PDF (SDD 22)

Fecha: 2026-11-22. Cambio aditivo de contrato (`llm-service.openapi.yaml` 4.131.0). Migración V331.

- **Decisión anterior.** Un resumen del cuaderno (SDD 19, F10) se pedía y mejoraba en el chat y solo se podía
  guardar como nota con el alfiler. No había forma de acordar su estructura ni de llevarlo a un documento.
- **Motivo.** Pedido de la dueña del servicio: que el alumno acuerde con el profesor del cuaderno cómo es el resumen
  (qué temas, en qué orden, qué profundizar) y lo descargue como PDF desde «Mis fuentes».
- **Regla vigente.** [SDD 22](../03-capacidades-de-ia/rag-e-ingesta/22-sdd-cuaderno-resumen-pdf.md):
  - Cada resumen trae su plan (V331, `notebook_summary_plans`). Lo propone el modelo en un bloque `<plan>` que nunca
    se publica; si no es válido, sale de los subtítulos del resumen. El alumno retoca a mano el del último resumen
    (`/messages/{id}/summary-plan`) con control de versión.
  - El 📌 sigue guardando la nota, sin cambios. «Crear PDF» vive solo en el panel y en `/pdf` (decisión de pantalla).
  - `POST /messages/{id}/summary-pdf` congela el plan, la configuración y las fuentes elegidas de la conversación,
    cobra una interacción cada dos hojas (límite del curso o techo de la key propia) y deja la fuente `kind: pdf` en
    cola. `NotebookPdfWorker` escribe sección por sección en tramos de ~1,5 hojas (`NotebookPdfWriter`), maqueta con
    PDFBox (`PdfBoxSummaryRenderer`), condensa una vez si sobra más de una hoja y deja el PDF para descargar
    (`/sources/{id}/file`) y para la cola de lectura, que lo indexa como un archivo. Un fallo del modelo se reintenta
    (3 intentos); al agotarse, la fuente queda fallida y las interacciones se devuelven.
  - Límites: el PDF ocupa un lugar del tope de archivos; `/settings/pdf` (docente, con cualquier key: con la de la
    institución solo restringe, también `max_files`) y `/admin/notebook/settings/pdf` (ADMIN). Una organización sin
    configuración guardada tiene el PDF apagado; además rige `llm.agent.notebook.pdf.enabled` (apagado por defecto).
- **Diferencias con el SDD, resueltas al implementar.**
  1. Plan de respaldo desde los subtítulos cuando el modelo no devuelve uno válido (el SDD decía «sin plan»).
  2. El texto del PDF se indexa leyendo el propio PDF y no el Markdown: las citas apuntan a la página real y se reusa
     la ingesta de siempre (troceo, embeddings, saneado).
  3. Los límites del PDF van en un sub-recurso (`/settings/pdf`) y no como campos de `/settings`: se editan con otra
     regla que el resto de la sección. `DELETE /settings` también los borra (viven en la misma fila).
  4. Con la key de la institución, un `max_files` del docente más bajo que el de la organización ahora rige (Q11);
     uno más alto se ignora, como antes.
  5. Mientras se genera, la fuente queda en `QUEUED` con `next_attempt_at = infinity` en lugar de un estado nuevo.
  6. Con la política del curso cortada, los límites del PDF tampoco se editan (422 `field=answers_with`).
- **Documentos V2 corregidos.** SDD 22, OpenAPI 4.131.0, este registro.
- **Responsable.** Dueña del servicio (aprobó migración, contrato y decisiones el 2026-11-22).
- **Evidencia de prueba.** `SummaryPlanTest`, `PdfConfigAndBudgetTest`, `SummaryPlanJsonTest`, `SummaryPlanReplyTest`,
  `SummaryPlanServiceTest`, `NotebookPdfSettingsServiceTest`, `NotebookPdfServiceTest`, `NotebookPdfContextTest`,
  `NotebookPdfWriterTest`, `NotebookPdfWorkerTest`, `PdfBoxSummaryRendererTest` (render real con PDFBox y lectura del
  texto), `NotebookPdfControllersTest`, `NotebookPdfSettingsControllerTest`, `NotebookPdfRuntimeHooksTest`, casos
  nuevos en `AgentChatNotebookGuardsTest`, `NotebookControllerTest`, `NotebookSourceControllerTest` y
  `NotebookCourseSettingsServiceTest`, `NotebookSummaryPdfIT` (Postgres real: planes, cascada, cola con
  `SKIP LOCKED`, el PDF fuera de la cola de lectura hasta estar escrito, un solo PDF activo, reintento, límites) y
  `OpenApiContractTest`.
- **Pendiente.** Probar con un modelo real que el bloque `<plan>` se respete y la calidad de las secciones; la
  pantalla (FE, SDD 22 §9).
