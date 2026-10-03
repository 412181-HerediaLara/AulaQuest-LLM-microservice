# Épica EP-11 «Generador de evaluaciones» — 2026-10-01

## Decisión anterior

El generador de evaluaciones estaba **diseñado** en
[`02-funciones-de-ia.md`](../03-capacidades-de-ia/02-funciones-de-ia.md) (Parte 1) pero no tenía
épica: el plan de cinco sprints
([`05-plan-de-cinco-sprints.md`](../07-planificacion-y-trabajo-equipo/05-plan-de-cinco-sprints.md),
Parte 4) lo dejaba afuera con la condición de que «primero necesita una épica nueva», y
[`02-entregables-y-plan.md`](../01-vision-alcance-y-entrega/02-entregables-y-plan.md) lo marca como
«a confirmar». La épica EP-10 (desafío personalizado del alumno, RF-DES-05) excluye de forma
explícita generar exámenes completos.

## Motivo

Hacía falta un lugar propio para el generador **del docente**, con revisión humana obligatoria, que
no se mezclara con el desafío personalizado del alumno. Al revisar el diseño apareció además una
frontera que el borrador inicial había supuesto mal: el sandbox que ejecuta código es de **Tema 06**
y [`tema-06-sandbox-ejecucion.md`](../contracts/equipos/tema-06-sandbox-ejecucion.md) dice que
`llm-service` no lo invoca ni asume acoplamiento hasta que exista un contrato nuevo. Por eso la
verificación de la solución de referencia de un desafío práctico quedó como un spike y no como
construcción.

## Regla vigente

- Se crea **EP-11 · Generador de evaluaciones (F3)** con **8 historias** (7 de valor y 1 spike) y
  **47 tareas**, 217 h y 39 puntos sugeridos, todo en backlog y sin sprint asignado.
- Dos generadores distintos: **teórico** (preguntas con su fragmento fuente, entrega a Tema 04) y
  **práctico** (consigna, tests y solución de referencia, entrega a Tema 05).
- La revisión humana es obligatoria: nada se entrega sin la aprobación de un docente del curso. Un
  desafío práctico «no verificado automáticamente» se aprueba solo con confirmación explícita y queda
  marcado.
- La solución de referencia solo la ve el docente; el código generado no se ejecuta en este servicio.
- **No se escribió ninguna migración, contrato ni código.** Las tareas de base de datos de
  LLM-EP11-H01 y LLM-EP11-H03 esperan aprobación explícita del equipo.
- La épica es una **propuesta**: el generador sigue «a confirmar» hasta que el Product Owner decida.

## Fuentes

- Épica y fichas: [`epicas/ep-11.md`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/epicas/ep-11.md),
  [`historias/ep-11/`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-11/README.md),
  [`tareas/ep-11/`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/tareas/ep-11/README.md).
- Catálogo: [`epicas/README.md`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/epicas/README.md)
  y [`04-backlog-ejecutable.md`](../07-planificacion-y-trabajo-equipo/04-backlog-ejecutable.md).
- Taiga (proyecto «Plataforma de Aprendizaje Gamificado de Programación»): épica ref 4606; historias
  ref 4607, 4615 a 4621; tareas ref 4608 a 4614 y 4622 a 4661.

## Documentos corregidos

Se agregaron los archivos de EP-11 y se actualizaron los índices de épicas, historias, tareas y el
catálogo del backlog ejecutable (fila EP-11 y la frontera con EP-10). No se modificó ningún documento
histórico ni `AGENTS.md` / `CLAUDE.md`.

## Pendiente

1. El Product Owner confirma el alcance del generador y define el requisito RF que lo respalda: hoy
   ninguno lo pide (RF-DES-05 es la IA personalizada del alumno, de EP-10).
2. Se decide quién construye el trabajo de generación durable compartido: la historia LLM-EP11-H01 o la
   historia «Que la generación del desafío sea durable…» de EP-10 (ref 4030 en Taiga).
3. Contratos con Tema 04 y Tema 05 (entrega) y con Tema 06 (spike de verificación): hoy no existe ninguno.
4. Aprobación del equipo para las migraciones de solicitudes, borradores y revisiones.

## Responsable y evidencia

Cargado en Taiga y verificado el 2026-10-01: la épica ref 4606 reporta 8 historias y las 47 tareas
cuelgan de sus historias (refs contiguos 4608–4614 y 4622–4661). Los totales de los índices del repo
se generaron a partir de las mismas fichas y coinciden: 217 h, 47 tareas, 39 puntos sugeridos.
