# ADR-030: alcance de `llm-service` en el evaluador de desafíos prácticos

Fecha: 2026-10-25. Épica «#345 · G03 Evaluador», US #12694. Responsable: Lucas Quevedo Jaime.
Rama: `feature/adr-030-alcance-evaluador-practicos`.

## Decisión anterior

- El reparto con Desafíos Prácticos solo estaba en el contrato de inferencia 0.2.0 y en los registros del
  [2026-10-22](2026-10-22-g03-inferencia-practical-grader.md) y del
  [2026-10-23](2026-10-23-g03-evaluador-practicos-breaker-propio.md).
- La US #12694 proponía que `llm-service` fuera dueño del perfil de rúbrica y de su calibración, lo que
  contradecía el contrato y el código.

## Motivo

Dejar por escrito, en la carpeta de gobierno, qué hace el servicio en la línea del práctico y qué no, antes de
encender `llm.inference.practical.enabled` en un servidor.

## Regla vigente

[ADR-030](../00-gobierno-y-evolucion/adr/ADR-030-alcance-del-evaluador-de-desafios-practicos.md):

- `llm-service` presta inferencia y Desafíos Prácticos es dueño del evaluador, la rúbrica y la nota.
- El servicio no publica la nota práctica, no guarda rúbricas prácticas, no ejecuta el repositorio del alumno
  y borra el pedido al terminar la operación.
- `PRACTICAL_GRADER` no se calibra.
- El ADR lista los contratos afectados, su responsable y su estado de acuerdo.
- `llm-service` no interpreta la salida; solo quita la envoltura de un único bloque markdown con JSON válido.

## Documentos corregidos

- `docs/00-gobierno-y-evolucion/adr/ADR-030-alcance-del-evaluador-de-desafios-practicos.md` (nuevo).
- `docs/00-gobierno-y-evolucion/02-decisiones-y-pendientes.md`: entrada ADR-030 y aclaración en C-4 (la
  decisión sigue vigente; no habilita un corrector propio) con remisión al ADR.
- `docs/00-gobierno-y-evolucion/01-fuentes-de-verdad-y-convenciones.md`: aclaración del 2026-10-25 bajo §5.1 y
  scope `llm.inference.invoke` en la fila de `practice-service` de §6, con la nota de los dos nombres de Tema 05
  (`practice-service` como servicio, `practical-challenge-service` como identidad de plataforma).
- `docs/registro/README.md`: índice.

## Pendiente

- Conformidad escrita del profesor.
- Confirmación por escrito del equipo del API Gateway sobre la ruta y el scope `llm.inference.invoke`.
- Unificar el nombre de Tema 05 en la documentación (`practice-service` frente a `practical-challenge-service`).

## Evidencia

Solo documentación: sin código, migraciones ni cambios de contrato. Se verificaron los enlaces relativos y
`git diff --check`. Ningún test lee estos archivos; los de contrato leen `docs/contracts/*.yaml`, que este ADR
no toca.
