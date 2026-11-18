# Cuaderno del alumno: identidad del material en Cursos (`content_id`)

Fecha: 2026-11-17. Aditivo y retrocompatible. Sin migración. OpenAPI 4.99.0.

## Qué cambia
- `GET /courses/{courseId}/agent/notebook/sources` suma `content_id` (string, nullable, no requerido) en cada fuente.
  En una fuente del curso es el valor de `llm.rag_documents.content_id` del documento, que llega desde Cursos por
  `courses.events`; en una fuente propia (`origin: own`) es siempre `null`, y en un documento sin `content_id` (subida
  manual anterior a EP-09) también. El front lo usa para abrir el visor de Cursos y oculta «Ver material» si es `null`.
- `llm-service` no descarga ni sirve el archivo, y no suma ningún llamado ni contrato con Cursos: solo expone un dato que
  ya tiene en su base (columna de V59, ya leída por `RagDocumentRepository.findActiveByCourse`). No se expone
  `object_ref` ni `source_url`.
- La respuesta sigue plana: `SourceView` pasó a tres records anidados (`Identity`, `Placement`, `Status`) con
  `@JsonUnwrapped`, para no pasar de 6 componentes sin cambiar el JSON.

## Para confirmar con Tema 02 (Cursos)
1. Que `rag_documents.content_id` sea el mismo `courseContentId` que acepta
   `GET /course/course-contents/{id}/download-url` (el visor `/courses/{cohorte}/files/{courseContentId}`).
2. **Deduplicación por contenido (V158/V160).** Varios materiales de una cohorte con el mismo contenido comparten un
   solo documento, y `rag_documents.content_id` es el del material canónico (el más antiguo). Un alumno puede ver ese
   documento a través de otro material, y el canónico podría estar en una sección que no tiene disponible. Si Cursos
   restringe la descarga por sección, «Ver material» podría responder 403 en ese caso. `llm-service` no cambia esto
   (no se toca ningún contrato con Cursos): hay que saber si Cursos lo permite.

## Pruebas
`AgentChatServiceTest` (el `content_id` del documento, `null` si no tiene o está en blanco, y que solo se consulta la
cohorte del alumno y nunca se muestra un documento fuera de su alcance), `NotebookControllerTest` (fuente del curso con
`content_id`, propia y vieja con `null`, JSON plano sin datos de almacenamiento) y `OpenApiContractTest` (campo opcional
y nullable).
