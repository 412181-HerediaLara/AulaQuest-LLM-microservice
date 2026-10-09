# Historias de usuario — EP-11 · Generador de evaluaciones (F3)

> Fichas en el formato del [template oficial de Historia de Usuario de la Wiki de Taiga](../../../10-plantillas/historia-de-usuario-taiga.md).
>
> **Fuente de verdad:** Épica: [`../../epicas/ep-11.md`](../../epicas/ep-11.md) (Taiga ref 4606). Requisito: hoy ningún RF vigente pide el generador del docente; lo define el Product Owner al confirmar el alcance (RF-DES-05 es la IA personalizada del alumno, de EP-10).
> **Prerequisitos:** decisión del Product Owner sobre el alcance, consulta de material por cohorte, y contratos con Tema 04, Tema 05 y Tema 06 (este último solo para el spike).
> **Frontera con EP-10:** EP-10 es el desafío personalizado que pide el **alumno**; EP-11 es el generador del **docente**, con revisión humana obligatoria.

## Índice

| ID | Título | Tipo | Taiga | Prioridad | Puntos sug. | h (plan) | Tareas SMART | Estado |
|---|---|---|---|---|---:|---:|---|---|
| [LLM-EP11-H01](h01.md) | Pedir la generación de una evaluación y seguir su estado | HU de valor | ref 4607 | Must | 5 | 35 | [`ep-11/h01.md`](../../tareas/ep-11/h01.md) | ⚪ Borrador |
| [LLM-EP11-H02](h02.md) | Generar preguntas teóricas con el fragmento fuente de cada una | HU de valor | ref 4615 | Must | 8 | 44 | [`ep-11/h02.md`](../../tareas/ep-11/h02.md) | ⚪ Borrador |
| [LLM-EP11-H03](h03.md) | Revisar las preguntas teóricas generadas y aprobar el conjunto | HU de valor | ref 4616 | Must | 5 | 42 | [`ep-11/h03.md`](../../tareas/ep-11/h03.md) | ⚪ Borrador |
| [LLM-EP11-H04](h04.md) | Generar un desafío práctico con consigna, tests y solución de referencia | HU de valor | ref 4617 | Must | 8 | 35 | [`ep-11/h04.md`](../../tareas/ep-11/h04.md) | ⚪ Borrador |
| [LLM-EP11-H05](h05.md) | Spike: decidir con Tema 06 si se verifica la solución de referencia | Spike | ref 4618 | Could | 2 | 10 | [`ep-11/h05.md`](../../tareas/ep-11/h05.md) | ⚪ Borrador |
| [LLM-EP11-H06](h06.md) | Revisar el desafío práctico generado y aprobarlo | HU de valor | ref 4619 | Must | 3 | 19 | [`ep-11/h06.md`](../../tareas/ep-11/h06.md) | ⚪ Borrador |
| [LLM-EP11-H07](h07.md) | Entregar la evaluación aprobada al servicio dueño sin duplicarla | HU de valor | ref 4620 | Could | 5 | 22 | [`ep-11/h07.md`](../../tareas/ep-11/h07.md) | ⚪ Borrador |
| [LLM-EP11-H08](h08.md) | Ver cuánto cuesta y cuánto sirve la generación | HU de valor | ref 4621 | Should | 3 | 16 | [`ep-11/h08.md`](../../tareas/ep-11/h08.md) | ⚪ Borrador |
| [LLM-EP11-H09](h09.md) | Proteger la generación guiada contra instrucciones inyectadas | HU de valor | ref 5354 | Should | 3 | 24 | [`ep-11/h09.md`](../../tareas/ep-11/h09.md) | 🟡 En curso |
| [LLM-EP11-H10](h10.md) | Llevar la demo del generador a Angular con componentes reutilizables | HU técnica / Frontend | ref 7085 | Should | 5 | 24 | [`ep-11/h10.md`](../../tareas/ep-11/h10.md) | 🟢 Terminada |
| **Total EP-11** | | | | | **47** | **271** | **61 tareas** | |

> **Total horas estimadas EP-11:** 247 h: 223 h de H01 a H08 en backlog, sin sprint asignado, y 24 h de H09 en el sprint G03 - Sprint 2. Desglose en tareas SMART en [`tareas/ep-11/`](../../tareas/ep-11/README.md).

**Orden de construcción sugerido:** H01, H02, H03, H04, H05, H06, H08 y H07 al final, porque depende de contratos con otros equipos.

**Primera entrega (decisión del 2026-10-01):** una demo local del generador teórico con H01, H02 y H03. Orden, alcance y decisiones en [`docs/registro/2026-10-01-generador-teorico-demo-local.md`](../../../../registro/2026-10-01-generador-teorico-demo-local.md).
