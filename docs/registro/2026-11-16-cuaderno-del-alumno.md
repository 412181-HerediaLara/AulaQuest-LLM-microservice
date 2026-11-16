# Cuaderno del alumno: fuentes propias, etiquetas y varias conversaciones

Fecha: 2026-11-16. Aditivo. Migraciones V266 (fuentes propias y etiquetas) y V267 (conversaciones). OpenAPI 4.83.0 a 4.86.0.
Diseño por fases en [`18-sdd-cuaderno-del-alumno.md`](../03-capacidades-de-ia/rag-e-ingesta/18-sdd-cuaderno-del-alumno.md).

## Qué cambia
- El cuaderno es el chat 1 a 1 del agente del curso mirado como cuaderno de estudio: `GET`, `GET /sources` y
  `POST /messages` bajo `/courses/{courseId}/agent/notebook`. Misma cuota diaria (40), mismo cobro `AGENT_CHAT` y mismo
  historial que el chat; responde estricto con las fuentes elegidas y con tono pedagógico. Apagado por defecto
  (`llm.agent.notebook.enabled`).
- Fuentes propias del alumno (archivos, links y videos de YouTube): privadas, indexadas en tablas aparte
  (`notebook_sources`, `notebook_source_chunks`) y leídas por un worker propio. Indexar es gratis para el alumno.
  Al archivarse la cohorte se borran todas.
- Recuperación combinada del curso y las propias, con `own_source_ids` en la pregunta y `origin` (`course` | `own`) en
  las citas. Etiquetas solo sobre fuentes propias.
- F5: varias conversaciones por alumno y curso (`/conversations`, `GET /messages` con `conversation_id` opcional). La de
  por defecto es implícita (`conversation_id` NULL): contiene el historial anterior y el de la burbuja.
- Reindexado: una fuente propia cuyo vector es de otro modelo de embeddings que el activo en su cohorte se vuelve a
  vectorizar desde su texto guardado (`NotebookReindexWorker`); mientras tanto la búsqueda la excluye.

## Decisiones
- Una conversación ajena o inexistente responde 404 `LLM_NOTEBOOK_SOURCE_NOT_FOUND`, el mismo código que las fuentes y las
  etiquetas, para no sumar un código al catálogo.
- Los bytes de un archivo se descartan al terminar la lectura, por eso el reindexado reutiliza el texto y no relee el origen.
- Borrar una conversación borra sus mensajes (`ON DELETE CASCADE`). Borrar una fuente deja las citas de turnos viejos
  apuntando a una fuente que ya no existe: el historial las conserva.
- La burbuja no cambia: sin `conversation_id` todo sigue en la conversación por defecto.

## Queda abierto
- La prueba de punta a punta en el laboratorio con un curso real y la activación por entorno (F6).
- El frontend (F4 y el selector de conversaciones de F5) vive en `2026-PIV-TPI-FE`, rama `feature/course-notebook`.
- No hay tope de conversaciones por alumno: el SDD no lo definió.
