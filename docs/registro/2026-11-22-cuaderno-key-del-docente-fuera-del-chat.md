# Cuaderno: la key del docente no se veía fuera del chat

Fecha: 2026-11-22. Fix, sin cambios de contrato ni de base.

- **Síntoma.** En producción, con la key del docente activa para el Asistente del cuaderno, la sección Cuaderno del curso decía "key de la institución" (`answers_with: INSTITUTION`), no dejaba editar (todo `PUT` 422 con `field=answers_with`) y los alumnos nunca veían los valores que fijó el docente.
- **Causa.** `NotebookCourseSettingsService` preguntaba `AgentChatPolicy.personalFirst(curso)` fuera de una llamada de IA. La key se busca con la atribución vigente (`AiCallScope.current()`) y, sin ninguna, es `AiCallAttribution.NONE`: sin curso, `PersonalKeyRouting` no encuentra activación y la respuesta era siempre "institución". El chat no tenía el problema porque arma su atribución antes de preguntar.
- **Arreglo.** Fuera de una llamada, el servicio arma la atribución del curso (`AiCallDomain.AGENT`, el curso y sin usuario: la key del uso `agent` es del curso). Dentro de una llamada (el chat del alumno) se sigue usando la atribución que ya rige, sin cambios. Si la política del curso corta la función (OFF, o solo key del docente sin key activa), la configuración responde con la key de la institución, como antes: el corte lo sigue informando el chat (`AgentChatHttpIT`).
- **Pruebas.** `NotebookCourseSettingsTeacherKeyTest`, con `AgentChatPolicy` y `PersonalKeyRouting` reales (sin simular `personalFirst`): con la activación del curso responde con la key del docente; sin activación, con la de la institución; dentro de una llamada respeta su atribución. Con el servicio anterior el primer caso falla. Los tests y los IT del cuaderno y del chat siguen como estaban.
- **Revisión de la PR (#549).**
  - Tope del alumno: el chequeo previo del chat (`ensureAvailable`) corre fuera de la llamada y no veía el tope del alumno con la key del docente, mientras que el cobro sí. Ahora `NotebookInteractionAllowance` le pasa el alumno a `effective(curso, alumno)` en el chequeo, el cobro y el uso: los tres miran la misma ventana.
  - Atribución vigente: se usa solo si es del agente en el mismo curso (el chat). En cualquier otro caso se arma la del curso, conservando el alumno vigente si lo hay.
  - Corte de la función: la edición del docente responde 422 `answers_with` con un texto que dice que la política tiene cortado el agente, en lugar de "responde con la key de la institución".
  - `patch` resuelve la key del docente una sola vez.
  - Tests nuevos: tope del alumno (fuera y dentro de la llamada), función cortada (configuración y edición) y `update` con la key activa.
