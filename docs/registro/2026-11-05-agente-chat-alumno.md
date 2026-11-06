# Agente — Chat 1 a 1 con cada alumno, solo con el material que tiene disponible

Fecha: 2026-11-05. Rama `feature/agente-chat-alumno` (base `origin/develop` 05a0c7430).
Contratos: OpenAPI 4.51.0 (aditivo): `GET /courses/{courseId}/agent/chat`,
`POST /courses/{courseId}/agent/chat/messages` y el código `LLM_AGENT_CHAT_UNAVAILABLE`. AsyncAPI sin cambios.
Migración Flyway: `V212__agent_chat_messages.sql` (tabla nueva, aditiva). La tabla del historial se acordó con
el dueño del pedido junto con el plan de la feature (AGENTS §3.1).

---

## Decisión anterior

- El @agente respondía menciones en el canal grupal del curso y en los foros, donde todos leen. Por eso solo
  citaba material de secciones abiertas para todo el curso (`PublicMaterialService`): una sección restringida
  por grupo quedaba cerrada para todos.
- No había forma de conversar con el agente en privado ni de acotar sus respuestas a lo que un alumno puntual
  tiene disponible.

---

## Motivo

- El agente sale del chat grupal y pasa a un widget de la vista del curso: un chat por alumno y por curso.
- Tiene que nutrirse **solo** del material que el alumno tiene disponible para ver, y saber cómo está
  organizado por unidades.
- Por ahora va con la key del sistema, y respeta el cupo diario y, si el curso cobra, los créditos del alumno.
- Sin cambios en Cursos: lo que el servicio no puede saber desde acá queda cerrado.

---

## Regla vigente

1. **Material disponible del alumno** (`StudentMaterialScope`, `StudentSections`).
   - Una sección está disponible si ella y cada padre están activos y visibles y su restricción se cumple
     para el alumno.
   - Se evalúan las fechas (`DATE`) y los grupos (`GROUP`): los grupos salen de los participantes de Cursos
     (`course.enrollment.read`, la misma lectura cacheada del roster).
   - Un prerrequisito (`SECTION_COMPLETED`) no tiene lectura de servicio en Cursos y deja la sección cerrada,
     igual que un operador desconocido: el alumno puede ver menos material del que tiene, nunca más.
   - Entran al RAG solo los documentos de material de Cursos con sección conocida, de una sección disponible
     o de la cohorte (`MaterialSectionPort.studentDocuments`). Lo subido directo a llm y el material sin
     sección conocida quedan afuera.
   - La estructura del curso se cachea 60 s (`llm.agent.public-sections-cache-ttl-seconds`). Si Cursos no
     responde, el alumno queda sin material y el agente contesta igual, con el aviso de que no sale del
     material.
2. **Unidades.**
   - El modelo recibe las unidades disponibles y las que el alumno ve bloqueadas (`on_unmet = LOCKED`),
     y cada fragmento marcado con su unidad.
   - Una unidad oculta, o que Cursos esconde sin cumplir su restricción, no se nombra.
   - Si preguntan por un tema de una unidad bloqueada, el agente dice en qué unidad lo va a ver y da solo
     una idea general.
3. **Conversación.**
   - Mismas etiquetas, citas, aviso y control de largo que el agente conversacional del canal, con un
     prompt de chat privado y respuestas de hasta 1200 caracteres.
   - No pasa por la moderación de las menciones: aquella existe porque la respuesta se publicaba para todo
     el curso, y su `decide()` es el camino determinista que se está retirando
     (`ModerationDeterministicEngineRetiredTest`). El chat es privado; si hiciera falta, el camino vigente es
     el de candidatos (`decideCandidate`), que suma latencia y puede retener la respuesta.
   - Lee los últimos 6 mensajes del historial (`llm.agent_chat_messages`).
4. **Key del sistema.**
   - `ModelInvocationService.invokeWithSystemKey` no prueba la key personal del docente, aunque el curso
     tenga activas la del agente o la del tutor.
   - La atribución es `AiCallDomain.AGENT`.
5. **Límites.**
   - Cupo diario propio `agent_chat` (`llm.agent.chat.daily-quota`, 30): 429 `LLM_QUOTA_EXCEEDED`.
   - Créditos con el flujo `AGENT_CHAT` del presupuesto multidominio: 429 `LLM_AI_BALANCE_EXHAUSTED` si el
     curso cobra. Como todo flujo, no cobra hasta que se lo active en `llm.gateway.economy.multidomain.flows`.
6. **Plazo.**
   - Cada llamada al modelo del chat tiene 20 s (`llm.agent.chat.invocation-timeout-ms`), porque el alumno
     espera con la conexión abierta y el Gateway corta a los 25 s.
   - Un reintento con la misma `Idempotency-Key` devuelve el turno guardado sin volver a llamar al modelo.
7. **Menciones.**
   - `llm.agent.mentions.enabled` (apagado por defecto) deja de atender menciones en el canal y los foros:
     se descartan como en un curso sin agente.
   - `GET /courses/{id}/agent/availability` responde false, así el front deja de ofrecer @agente.
   - Las ITs de menciones lo prenden en `application-test.yml`.

---

## Límites conocidos

- Sin lectura de servicio del avance del alumno en Cursos, las unidades con prerrequisito quedan afuera
  aunque el alumno ya las haya desbloqueado. Se resuelve con un endpoint de Cursos de secciones disponibles
  por alumno.
- Los desbloqueos que calcula el roadmap no se consideran.
- En el server compartido, Cursos rechazaba el token del servicio. Mientras siga así, el chat no puede
  verificar la membresía del alumno y responde 503, y no lee las unidades, así que el alumno queda sin
  material.
