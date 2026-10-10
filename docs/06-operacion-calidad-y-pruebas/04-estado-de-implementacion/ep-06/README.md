# EP-06 · Evaluación, score y auditoría académica — estado

> No existe `docs/historias/ep-06/` todavía — no hay ninguna HU escrita para esta épica. Esta
> auditoría (2026-09-12) parte directamente del objetivo de
> [`epicas/ep-06.md`](../../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/epicas/ep-06.md) y de las recetas de
> [`35-backlog-ejecutable.md`](../../../07-planificacion-y-trabajo-equipo/04-backlog-ejecutable.md) (S6, S7), no de una ficha.

## Índice

| Ítem | Estado | Nota en una línea |
|---|---|---|
| [evaluacion-y-apelacion](evaluacion-y-apelacion.md) | 🔴 No iniciado | Cero código propio; lo que parecía EP-06 resultó ser EP-04 (compuerta de calibración), ya migrado a [`ep-04/pending-evaluations-gate.md`](../ep-04/pending-evaluations-gate.md) |
| [seguridad-de-la-transcripcion](seguridad-de-la-transcripcion.md) | 🟡 Parcial | La transcripción sale saneada y delimitada hacia el proveedor y las justificaciones se revisan antes de publicarse (tareas #5004, #5005, #5006, #5026), el límite de reintentos es configurable (#5027) y se detectan señales de manipulación y el docente ve la marca de revisión en su listado (#5028, #5029), y los avisos rechazados ya no guardan la transcripción (#5007); faltan las pruebas de regresión (#5008) |
| [bloqueo-de-cierre-de-curso](bloqueo-de-cierre-de-curso.md) | 🟡 Parcial | El servicio de cursos puede consultar cuántos intentos siguen sin nota (tareas #5017, #5019, #5020); falta el acuerdo con ese equipo (#5018) |

## Resumen

Búsqueda exhaustiva (`grep` de score/apelación/override/appeal + lectura de los 6 archivos con
nombres relacionados a "evaluation") sobre todo `llm-service/src/main/java`: **no hay ningún
consumidor de eventos, evaluador de intento real, tabla de evaluación, publicador de resultados,
ni mecanismo de apelación u override.** El detalle CA-por-CA está en
[`evaluacion-y-apelacion.md`](evaluacion-y-apelacion.md), incluida una **contradicción de alcance
entre `sprints/README.md` y `00-fuentes-de-verdad-y-convenciones.md`** sobre si esto es parte del
corte actual del proyecto o no — es la decisión más importante para poder responder "¿cuántos
sprints faltan?" con un número real.
