# El agente puede citar todo el material mientras Identity no otorgue los scopes de secciones

Fecha: 2026-10-24. Épica «#345 · G03 Evaluador» / agente `@agente` (EP-13). Responsable: Constantino Picco.
Rama: `fix/agente-material-sin-scopes` (desde `develop` 0a5f8a362).

## Decisión anterior

- [agente-chat-y-foros](2026-10-22-agente-chat-y-foros.md): en lugares públicos el agente cita solo material de
  secciones de Cursos abiertas para todo el curso. `PublicMaterialService` pide a Cursos las secciones y sus
  restricciones con un token M2M de scopes `course.sections.read course.restrictions.read course.activities.read`
  (`GatewayCourseSectionsClient`); si Cursos no responde, ninguna sección cuenta como abierta (fail-closed).
- La sección de cada material la guarda el listener de Cursos en `rag_material_sections` (V180); el material
  indexado antes queda sin sección conocida hasta que corra el backfill (apagado) o se vuelva a publicar.
- `tpi-integration.yml` declaraba en `needs` `course.enrollment.read`, `course.activities.read`,
  `course.cohorts.read` y `backoffice.parameters.read`, pero no los dos scopes de secciones.

## Motivo

El informe «Caminos con IA y sin IA» del 2026-10-24 marcó `FALLA` en la mención `@agente` con IA: responde «No
encontré esto en el material» aunque el material lo tiene. Verificado en el server 2 el 2026-10-24 (solo lectura):

1. Users rechaza el token: `POST /api/users/public/auth/token` con `scope=course.sections.read` responde 400
   «Scope 'course.sections.read' is not allowed for this client», igual con `course.restrictions.read`
   (y con `course.cohorts.read` y `backoffice.parameters.read`, que sí están en `needs`: declararlos no los
   otorga). `course.enrollment.read` y `course.activities.read` sí se emiten. Como el cliente pide los tres
   scopes en un solo token, el pedido entero falla, `openSections` queda vacío y el agente solo podría citar
   material sin sección.
2. Ninguna cohorte probada tiene secciones registradas: `rag_material_sections` tiene 2 filas en toda la base.
   Los dos PDF activos de «Programacion IV» se indexaron el 2026-10-18, antes de V180, y su sección es
   desconocida: `PUBLIC_DOCUMENTS` los excluye, `documentsFor` devuelve vacío, la recuperación no trae ningún
   fragmento y la mención termina `abstained`. Las cuatro menciones del 23 y 24/10 en `llm.agent_mentions`
   terminaron así.

Aunque Identity otorgue los scopes mañana, el punto 2 sigue: el material viejo no tiene sección hasta que corra
`MaterialSectionBackfillWorker` (`LLM_AGENT_SECTION_BACKFILL_ENABLED=true`) o se vuelva a publicar.

## Regla vigente

1. **Switch `llm.agent.public-material-filter`** (`LLM_AGENT_PUBLIC_MATERIAL_FILTER`, por defecto `true`). En
   `false`, `AgentMentionServiceConfig` arma la recuperación sin `PublicMaterialService` y el agente busca en todo
   el material del curso, como el tutor y el chat RAG; se loguea un `WARN` al arrancar porque en un lugar público
   puede citar material de secciones restringidas u ocultas. Es una salida temporal **solo para un entorno
   efímero de laboratorio**: `compose.server.yaml` fija el filtro en `true` y no lo lee del `.env`, para no
   exponer material restringido en el servidor compartido. Mientras Identity no emita los scopes, el agente se
   abstiene; con los scopes otorgados y el backfill corrido, el switch queda en `true`.
2. **`tpi-integration.yml`** declara en `needs` `course.sections.read` y `course.restrictions.read`, que Cursos
   ofrece (`tpi-course/tpi-integration.yml`). El alta del scope en Users sigue siendo externa.
3. `compose.server.yaml` fija `LLM_AGENT_PUBLIC_MATERIAL_FILTER=true` y no lo toma del `.env`: desactivarlo en el
   servidor compartido expondría material de secciones restringidas u ocultas. Para probar `false`, usar un
   compose efímero de laboratorio, nunca el del servidor.

Sin migración, sin cambio de contratos ni dependencias nuevas.

## Qué queda igual

- La regla de material público de 2026-10-22 es la vigente: el switch no la cambia, la suspende por configuración.
- El tutor y el chat del material siguen buscando en todo el material del curso.
- El backfill de secciones sigue apagado por defecto y sigue necesitando los tres scopes en un token.

## Pendiente

- **Identity / plataforma:** registrar para el cliente `llm-service` los scopes `course.sections.read`,
  `course.restrictions.read`, `course.cohorts.read` y `backoffice.parameters.read` (`tpi-system-compose`).
- **Server 2, después del alta:** `LLM_AGENT_SECTION_BACKFILL_ENABLED=true` una vez para completar las secciones
  del material indexado antes de V180, y `LLM_AGENT_PUBLIC_MATERIAL_FILTER=true`.
- Opcional: que `GatewayCourseSectionsClient` pida un token por scope, así un scope faltante no invalida los otros.

## Evidencia

- `AgentMentionServiceConfigTest`: con el filtro apagado la recuperación va sin `PublicMaterialService`; con el
  filtro prendido, con él. `AgentMentionPublicMaterialTest` y `PublicMaterialServiceTest` siguen cubriendo la regla.
- Gate de `AGENTS.md` §6.D: ver el PR.
