# Cuaderno: se guarda el original de las fuentes propias para la vista previa

Fecha: 2026-11-22. Back aditivo para el modal "Ver material" del front. Contrato 4.128.0 (4.127.0 antes de integrar develop), aprobado por Lucas.
Sin migración ni DDL: reutiliza `llm.notebook_source_uploads` (V271).

## Qué cambió

- **Retención.** `JdbcNotebookIngestionQueue.complete` ya no borra la fila de `notebook_source_uploads`: el original de
  todo archivo subido queda, tal cual, mientras exista la fuente. No hay umbral nuevo: lo acota el tope de tamaño que ya
  rige en el curso (`max_file_bytes`). Se borra con la fuente y con el curso por el `ON DELETE CASCADE` de V271.
- **Fallo definitivo (`fail(..., keepUpload = false)`): se sigue borrando.** Decisión: una fuente que no se pudo leer y no
  se puede reintentar no se ve ni se reintenta; conservar sus bytes solo ocupa espacio. Un fallo reintentable los conserva
  como antes, para el reintento.
- **Nada trata "hay fila en uploads" como pendiente.** La cola elige por `state` (`QUEUED` o `RUNNING` vencido);
  `claimNext` lee los bytes solo de la fuente reclamada; `requeue` solo vuelve a encolar fuentes `FAILED`; el reindexado
  trabaja sobre los fragmentos y no lee los bytes. Que la fila quede después de `READY` no relanza nada.
- **`has_original`.** `NotebookSource` (dominio) ya tenía 10 componentes, así que no se tocó: el dato sale de
  `NotebookSourcePort.withOriginal` (un `join` con `notebook_source_uploads`, en lote para el listado) y va en
  `SourceView.Status`. Links, videos, notas y fuentes del curso dan `false`.
- **`GET /courses/{courseId}/agent/notebook/sources/{sourceId}/file`** (`NotebookSourceFileController` +
  `NotebookSourceOriginalService`): mismo permiso y misma puerta que el texto (`llm.conversation.read`,
  `requireHumanStudent`, `requireAvailable`), solo el dueño por organización, curso y alumno. `inline` solo para
  `application/pdf` con firma `%PDF` (`HelpPdfExtractor.requirePdfSignature`); el resto `attachment` con su tipo, u
  `application/octet-stream` si el tipo guardado no se puede leer. Siempre `filename*`, `nosniff` y
  `Cache-Control: no-store, private`. Sin original o ajena: 404 `LLM_NOTEBOOK_SOURCE_NOT_FOUND` (RFC 7807).

## Pruebas

`NotebookSourceOriginalServiceTest` (PDF real incrustado, PDF falso o no PDF como descarga, 404),
`NotebookSourceFileControllerTest` (200 inline/attachment y cabeceras, tipo ilegible, 404 problem+json, 403 alumno no
activo, sin sesión) y `NotebookSourcesIT` con Postgres real: el original queda al terminar y se sirve; `has_original` en
la fuente y en el listado; el fallo definitivo lo borra (404); otro alumno recibe 404; borrar la fuente y archivar el
curso se lo llevan. El test que afirmaba que los bytes se borraban al terminar pasó a afirmar lo contrario.

## Fuera de alcance

Quitar el original por separado, cuotas de espacio por alumno, reindexar desde el original y el front.
