# Cuaderno: lo técnico del PDF en su configuración

Fecha: 2026-11-23. Cambio aditivo de contrato (`llm-service.openapi.yaml` 4.135.0). Sin migración.

- **Decisión anterior.** La configuración del PDF (`/admin/notebook/settings/pdf` y
  `/courses/{id}/agent/notebook/settings/pdf`) solo mostraba lo que fijaron el ADMIN y el docente. La bandera técnica
  `llm.agent.notebook.pdf.enabled` (apagada por defecto) y la guarda técnica de hojas (100) regían al crear el PDF,
  pero no aparecían en ninguna respuesta de configuración, y el máximo de hojas se podía guardar por encima de la guarda.
- **Motivo.** Pedido del front de la pestaña Cuaderno del ADMIN: con la bandera apagada, el ADMIN y el docente veían
  «prendido» y el alumno recibía 409 `LLM_NOTEBOOK_PDF_DISABLED`; con 500 hojas guardadas, el alumno no pasaba de 100.
- **Regla vigente.**
  - Las dos vistas suman, de solo lectura, `service_enabled` y `technical_max_pages`. `effective.pdf_enabled` no
    mezcla la bandera: sigue diciendo lo que configuraron las personas, para que el front distinga «lo apagó la
    institución» de «el servicio no lo tiene».
  - La vista del ADMIN suma `updated_at` y `updated_by`: el último guardado de la fila de la organización, que
    comparte con el resto del cuaderno (null sin configuración guardada).
  - Los dos `PUT` rechazan `pdf_max_pages` por encima de la guarda técnica, con cualquier key: 422 `VALIDATION_ERROR`,
    `field=pdf_max_pages`, `params = {min: 1, max: technical_max_pages}`. Las filas ya guardadas por encima no se
    migran; al crear el PDF se siguen recortando.
  - El `PUT` del ADMIN tiene su propio esquema de pedido (`NotebookPlatformPdfSettingsInput`): los campos de solo
    lectura se ignoran si vienen.
  - El 409 `LLM_NOTEBOOK_PDF_DISABLED` al crear o reintentar un PDF dice la causa en `params.reason`: `SERVICE`,
    `ORGANIZATION` o `COURSE`, en ese orden, con un `detail` distinto para cada una.
  - `compose.yaml` y `compose.server.yaml` pasan al contenedor `LLM_NOTEBOOK_PDF_ENABLED` (apagada por defecto),
    `LLM_NOTEBOOK_PDF_TECHNICAL_MAX_PAGES` y `LLM_NOTEBOOK_PDF_DEFAULT_MAX_PAGES`. Antes la bandera no se podía prender
    en ningún ambiente: compose solo pasa lo que lista en `environment:`. Para prender el PDF en un ambiente,
    `LLM_NOTEBOOK_PDF_ENABLED=true` en su `.env` y reiniciar `llm-service`.
- **Fuera de este cambio.** `pdf.disabled_reason` en `GET /courses/{id}/agent/notebook` (opcional en el pedido).
- **Evidencia de prueba.** `NotebookPdfSettingsServiceTest` (guarda técnica con la key del ADMIN, del docente y sin
  `max_files`; bandera y último guardado), `NotebookPdfSettingsControllerTest` (campos nuevos planos en el JSON de las
  dos vistas, el `PUT` ignora los de solo lectura), `NotebookSummaryPdfIT` (lectura de `updated_at`/`updated_by`),
  `NotebookPdfServiceTest` (`params.reason` con cada llave apagada).
