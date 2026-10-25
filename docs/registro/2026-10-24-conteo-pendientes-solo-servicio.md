# Conteo de evaluaciones pendientes: solo de servicio a servicio (2026-10-24)

**Fecha:** 2026-10-24 · **Tarea:** T11 de la tabla de correcciones de llm-service (T12 en el
informe del 2026-10-23, hallazgo A3) · **Contratos:** sin cambios · **Migraciones:** ninguna

## 1. Motivo

El barrido de solo lectura del 2026-10-23, hecho a mano con la sesión del profesor 1, encontró que
`GET /courses/{courseId}/pending-evaluations` responde 200 al docente y su hermano
`GET /courses/{courseId}/pending-evaluations/count` responde 401. El informe ofrecía dos opciones:
(a) dejar el conteo como M2M y que el front no lo use, o (b) sumar una variante para docentes.

## 2. Decisión

Se toma la opción (a), que no cambia el contrato:

- El conteo existe para que el servicio de Cursos decida si puede cerrar un curso (US #4996). El
  OpenAPI ya lo declara de servicio a servicio (`security: gatewayService`, scope
  `llm.evaluation.pending.read`).
- El front (`2026-PIV-TPI-FE`) no llama a `/pending-evaluations/count`: el panel del profesor usa
  `/pending-evaluations`, que sí lo atiende. El 401 salió de una llamada manual, no de una pantalla.
- El docente ya ve la misma información en el listado: el conteo y el listado salen del mismo
  criterio (`theCountMatchesTheAttemptsWithoutAScoreInTheTeacherListing`).

## 3. Evidencia

`CoursePendingEvaluationCountIT.aHumanTeacherOfTheCourseIsA401BecauseTheCountIsServiceOnly` fija
el comportamiento: un docente humano del curso recibe 401 en el conteo y 200 en el listado.

## 4. Si hiciera falta la opción (b)

Si una pantalla del docente necesitara el número, el cambio sería aditivo: aceptar al docente humano
del curso (`requireHumanTeacher` + `requireCourseTeacher`, como el listado) y sumar
`gatewayUser` a la seguridad del endpoint en el OpenAPI. Es un cambio de contrato y se acuerda con
el front antes de hacerlo.
