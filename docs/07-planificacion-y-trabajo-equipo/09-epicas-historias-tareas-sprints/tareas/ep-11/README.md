# Tareas SMART — EP-11 · Generador de evaluaciones (F3)

> Una ficha por historia, en el mismo patrón que [`../../historias/ep-11/`](../../historias/ep-11/README.md).
> Formato del [template oficial de Tarea de la Wiki de Taiga](../../../10-plantillas/tarea-taiga.md); método **SMART** ([`../README.md`](../README.md)). Cada tarea cuelga en Taiga de su Historia de Usuario bajo EP-11.
>
> **Fuente de verdad:**
> - Épica: [`../../epicas/ep-11.md`](../../epicas/ep-11.md).
> - Fichas padre de HU: [`../../historias/ep-11/`](../../historias/ep-11/README.md).
>
> **Regla de las tareas de base de datos:** ninguna migración se escribe sin aprobación explícita del equipo (tareas de LLM-EP11-H01 y LLM-EP11-H03).

---

## Índice

| Historia | Archivo | Tareas | h (plan) | Taiga (tareas) | Estado |
|---|---|---:|---:|---|---|
| [LLM-EP11-H01](../../historias/ep-11/h01.md) *(Pedir la generación de una evaluación y seguir su estado)* | [`h01.md`](h01.md) | 7 | 35 | 4608–4614 | ⚪ Borrador |
| [LLM-EP11-H02](../../historias/ep-11/h02.md) *(Generar preguntas teóricas con el fragmento fuente de cada una)* | [`h02.md`](h02.md) | 8 | 44 | 4622–4629 | ⚪ Borrador |
| [LLM-EP11-H03](../../historias/ep-11/h03.md) *(Revisar las preguntas teóricas generadas y aprobar el conjunto)* | [`h03.md`](h03.md) | 8 | 42 | 4630–4636 y 5324 | ⚪ Borrador |
| [LLM-EP11-H04](../../historias/ep-11/h04.md) *(Generar un desafío práctico con consigna, tests y solución de referencia)* | [`h04.md`](h04.md) | 7 | 35 | 4637–4643 | ⚪ Borrador |
| [LLM-EP11-H05](../../historias/ep-11/h05.md) *(Spike: decidir con Tema 06 si se verifica la solución de referencia)* | [`h05.md`](h05.md) | 4 | 10 | 4644–4647 | ⚪ Borrador |
| [LLM-EP11-H06](../../historias/ep-11/h06.md) *(Revisar el desafío práctico generado y aprobarlo)* | [`h06.md`](h06.md) | 5 | 19 | 4648–4652 | ⚪ Borrador |
| [LLM-EP11-H07](../../historias/ep-11/h07.md) *(Entregar la evaluación aprobada al servicio dueño sin duplicarla)* | [`h07.md`](h07.md) | 5 | 22 | 4653–4657 | ⚪ Borrador |
| [LLM-EP11-H08](../../historias/ep-11/h08.md) *(Ver cuánto cuesta y cuánto sirve la generación)* | [`h08.md`](h08.md) | 4 | 16 | 4658–4661 | ⚪ Borrador |
| [LLM-EP11-H09](../../historias/ep-11/h09.md) *(Proteger la generación guiada contra instrucciones inyectadas)* | [`h09.md`](h09.md) | 7 | 24 | 5355–5361 | 🟡 En curso |
| [LLM-EP11-H10](../../historias/ep-11/h10.md) *(Llevar la demo del generador a Angular con componentes reutilizables)* | [`h10.md`](h10.md) | 6 | 24 | 7094–7099 | 🟢 Terminada |
| **Total EP-11** | | **61** | **271** | | |

---

## Cómo se ordenan las tareas

Cada historia agrupa sus tareas según el orden de construcción de cátedra: contrato y amenaza, dominio y migración, caso de uso, adaptadores, seguridad y resiliencia, observabilidad, prueba E2E y demo y evidencia. Toda tarea es de una jornada efectiva o menos y lleva al menos una etiqueta de tipo de trabajo (Backend, Frontend, Testing, Base de Datos, DevOps, Documentación, Análisis, Diseño / UX-UI, Integración, Configuración, Seguridad, Investigación, Gestión u Otro).
