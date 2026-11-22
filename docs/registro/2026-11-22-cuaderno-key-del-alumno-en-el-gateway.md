# Cuaderno: el gateway deja salir la key del alumno

Fecha: 2026-11-22. Fix, sin cambios de contrato ni de base.

- **Síntoma.** Con su propia key, `POST /courses/{courseId}/agent/notebook/messages` respondía 500: el gateway rechazaba la key (`PersonalKeyNotAllowedException`).
- **Causa.** `GatewayTargetRevision` solo dejaba salir la key de un alumno en el asistente (dominio `ASSISTANT`, tutor o agente de código, con el intento de práctica abierto). El cuaderno llama con la función `AGENT` y el dominio `AGENT`.
- **Arreglo.** La compuerta también acepta la key con `AGENT` cuando la llamada sale del cuaderno de ese alumno en ese curso: `AgentChatService` abre `GatewayTargetRevision.StudentNotebook` (curso y alumno) solo alrededor de la invocación con la key del alumno en el cuaderno. Fail-closed: el agente del curso y las menciones usan `AGENT` sin abrirlo, y la key sigue exigiendo que el dueño sea quien llama y que siga siendo suya en la organización. Una key sin dueño ahora se rechaza en vez de fallar. El camino del tutor y del agente de código no cambia.
- **Pruebas.** `GatewayStudentKeyTest`: acepta la llamada del cuaderno con la key propia; rechaza `AGENT` sin cuaderno, con otro curso u otro alumno, otra función u otro dominio, la key de otro alumno, una que ya no es suya y una sin dueño; el marcador se restaura al salir. `AgentChatNotebookGuardsTest`: la invocación con la key sale con el cuaderno abierto y al terminar se cierra.
