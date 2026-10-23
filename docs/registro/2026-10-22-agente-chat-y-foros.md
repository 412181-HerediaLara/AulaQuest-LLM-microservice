# El @agente en el canal del curso y en los foros (2026-10-22)

**Fecha:** 2026-10-22 · **Feature:** `feature/agente-chat-foros-rag` · **Contratos:** aditivo (OpenAPI
4.10.0 → 4.11.0, AsyncAPI 9.10.1 → 9.11.1) · **Migraciones:** V179 (`agent_mentions`) y V180
(`rag_material_sections`), aprobadas

---

## 1. Qué cambia

Un alumno o docente menciona `@agente` en el canal del curso (chat, Tema 11) o en un post, respuesta o
comentario de un foro (comunidad, Tema 14). El agente responde con el RAG del curso y cita sus fuentes.

| Decisión | Detalle |
|---|---|
| Chat grupal | El canal único del curso (`COURSE_GROUP`), no canales por grupo. |
| Foros | La respuesta es una **nota del agente**: no se vota, no se acepta y no cuenta como respuesta. |
| Transporte | Eventos, para chat y foros: `CHAT_AGENT_MENTIONED` / `COMMUNITY_AGENT_MENTIONED` → `AGENT_MENTION_RESOLVED`. El Gateway corta a 3 s y el modelo puede tardar 8 s. |
| Material | Solo de secciones de Cursos abiertas para todo el curso: visibles (ellas y sus padres), sin restricciones de grupo o prerrequisito y con las fechas abiertas hoy. El material sin sección y lo subido directo a llm cuentan como abiertos. |
| Habilitación | Un switch por curso (`GET`/`PUT /courses/{id}/agent`), del docente editor. `llm.agent.enablement-mode` sigue en `all` por defecto en este cambio: el flip a `per-course` es un rollout aparte, con los cursos activos habilitados antes. |
| Curso sin IA | El agente no responde (`DISCARDED`). |
| Desafíos | Comunidad no dispara `@agente` en posts de resolución de desafíos. |

## 2. Cómo funciona en llm-service

1. `AgentMentionListener` consume los dos eventos con su **grupo propio** (`llm-service-agent-mentions`):
   compartir `tema-07-llm-service-group` con el consumidor de reversiones de moderación repartiría las
   particiones de `chat.events`.
2. `AgentMentionEventService` aplica los controles del endpoint HTTP (rol, IA, switch, freno de bucles) y
   resuelve con `AgentMentionService`. Siempre devuelve un estado: por evento no hay a quién contestar un error.
3. `PublicMaterialService` pide a Cursos las secciones y sus restricciones (caché de 60 s) y deja buscar solo
   en los documentos citables (`PublicSections`, regla de dominio). Sin Cursos, ninguna sección cuenta como
   abierta. El filtro falla cerrado: si `/restrictions` responde sin `sections`, o el operador de una
   restricción no es `ALL`/`ANY`, la sección no se considera abierta.
4. El prompt va en `AgentPromptBuilder`: el material y la conversación van en bloques no confiables.
5. `AGENT_MENTION_RESOLVED` sale por el outbox en la misma transacción que la deduplicación.

La sección de cada material la guarda el listener de Cursos en `rag_material_sections` (V180).
`MaterialSectionBackfillWorker` completa la del material indexado antes de este cambio con el lote de
actividades de Cursos; lo que Cursos no devuelve (links, videos, material de cohorte) queda sin sección
conocida y el agente no lo cita hasta que se vuelva a publicar. El backfill está **apagado por defecto**
hasta que Cursos otorgue `course.activities.read`, y cada corrida procesa como máximo
`llm.agent.section-backfill.max-cohorts-per-run` cohortes (50 por defecto) para no generar una ráfaga de
llamadas. Los materiales irresolubles (links y videos) se reintentan en la próxima corrida: es un costo
conocido hasta que exista una columna que los marque como irresolubles.

## 3. Pendiente de otros equipos

- **Tema 11 (chat):** detectar la mención, emitir `CHAT_AGENT_MENTIONED`, publicar la respuesta del agente
  con sus citas y avisar al que preguntó.
- **Tema 14 (comunidad):** D19, la tabla de notas del agente, emitir `COMMUNITY_AGENT_MENTIONED` y mostrar la
  nota en el hilo.
- **Cursos / plataforma:** dar a llm-service los scopes `course.sections.read`, `course.restrictions.read` y
  `course.activities.read`. Sin ellos el agente solo cita material sin sección.

## 4. Lo que no cambia

- `POST /v1/agent/mentions` sigue funcionando con el mismo pedido (las citas suman `document_id` y
  `chunk_index`) y fuera de la OpenAPI: su control de llamador está en modo observación. El contexto
  del canal llega solo por el evento.
- El tutor y el chat del material siguen buscando en todo el material del curso.
