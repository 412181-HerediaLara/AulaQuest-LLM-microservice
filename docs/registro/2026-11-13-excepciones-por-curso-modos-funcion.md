# Excepciones por curso para modos por función (propuesto)

Fecha: 2026-11-13.

**Estado:** propuesta documental de la fase D; no hay implementación en este cambio.

## Decisión anterior

ADR-032 definía el modo y la política de fallback por función para toda la organización. El ADMIN no podía elegir cursos concretos.

## Motivo

El admin necesita elegir cursos donde una función use una política distinta de la regla organizacional.

## Regla propuesta

La política de la organización sigue como default. Una excepción reemplaza la política completa de la función en el curso, sin herencia campo por campo. Solo el ADMIN la gestiona; AGENT hereda el TUTOR efectivo del curso y TUTOR y AGENT dependen del MODERATOR efectivo de ese curso. Quitarla cambia el modo hacia la regla organizacional con motivo, vigencia y aviso según las reglas existentes, y es una baja lógica. Los cambios organizacionales dejan fuera del impacto y los avisos a los cursos con excepción activa.

## Fuentes y documentos actualizados

- Fuente de diseño: `plan-politica-por-curso.md`, decisiones 1 a 9 y secciones de datos, resolución, API, worker, impacto y avisos.
- `docs/00-gobierno-y-evolucion/adr/ADR-032-modo-por-funcion-y-caida-a-la-organizacion.md`: enmienda fechada.
- `docs/contracts/adendas/modos-por-funcion.md`: endpoints propuestos desde 1.8, validaciones y `course_exceptions`.
- Históricos relacionados: registro 2026-11-09 de modos por función.

## Pendientes y evidencia

La forma de ruta del historial por curso y el código específico del conflicto de versión se documentan como propuestas a confirmar en implementación. No se ejecutaron pruebas de software; se validan formato y consistencia documental en la revisión de este cambio.
