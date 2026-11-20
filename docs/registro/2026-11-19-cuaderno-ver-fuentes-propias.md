# Cuaderno: ver las fuentes propias

Fecha: 2026-11-19. Cambio aditivo de contrato (`llm-service.openapi.yaml` 4.108.0). Sin migración.

- **Brecha.** En "Mi cuaderno" las fuentes del curso abren el visor de Cursos (`content_id`, 4.99.0), pero las propias no tenían vista: `NotebookSource` no exponía la dirección de un link y los bytes de un archivo se borran de `notebook_source_uploads` cuando el worker termina de leerlo.
- **Decisión.** Sin guardar el original (habría requerido migración y política de retención). `NotebookSource` suma `url` (nullable), que sale de `notebook_sources.source_url` solo para `kind` `link` y `video`. Nueva ruta `GET .../agent/notebook/sources/{sourceId}/text`: el texto leído, por página, desde `notebook_source_chunks`, sin repetir el solapamiento entre fragmentos (`NotebookTextJoiner`, que busca el solapamiento hasta el configurado en el chunker para no comerse texto que se repite). Solo el dueño: ajena o inexistente es 404 `LLM_NOTEBOOK_SOURCE_NOT_FOUND`; antes de `ready` (o si falló) `pages` llega vacía.
- **Lo que no muestra.** No es el original: los bloques de código que el lector quita antes de partir (`CodeBlocks.withoutCode`) y los fragmentos que el saneador descarta por cortos no aparecen.
- **Documentos.** OpenAPI 4.108.0.
- **Pruebas.** `NotebookTextJoinerTest`, `NotebookSourceTextServiceTest`, `NotebookSourceTextControllerTest`, `NotebookControllerTest`, `NotebookSourcesIT` (texto de un archivo leído, vacío en cola, 404 para otro alumno) y `OpenApiContractTest`.
