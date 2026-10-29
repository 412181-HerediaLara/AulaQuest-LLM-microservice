# D1-009: retiro del worker de cascada sin invocadores

## Alcance

Se retira `CalibrationCascadeWorker` del backend. La búsqueda del tipo en el árbol Java solo
encontró su declaración y `CalibrationCascadeWorkerTest`: no había invocadores productivos,
un scheduler ni un listener que ejecutara `processNext`. Tampoco se localizó un productor
productivo de `calibration_cascade_tasks` en este árbol.

El método consultaba tareas `PENDING_GLOBAL_ACTIVATION` o `READY` y las marcaba `COMPLETED`.
No ejecutaba una recalibración ni implementaba la revisión docente. Activarlo automáticamente
no habría satisfecho las reglas funcionales D-47 y D-50.

Se retira también su prueba unitaria exclusiva. Antes del retiro se ejecutaron sus cuatro casos:
los cuatro pasaron, sin errores ni omisiones. No se elimina una prueba fallida para obtener verde.
Se conservan las pruebas del resto del flujo de calibración.

## Límites funcionales

Este cambio resuelve el código sin invocadores señalado en D1-009; no implementa la cascada
funcional pendiente ni cancela ese requisito. La especificación de subcalibración jerárquica
conserva la activación global, la vigencia gestionada por el micro del desafío y la revisión
docente antes de ejecutar una nueva subcalibración.

No se modifican tablas, migraciones históricas, endpoints, contratos, dependencias ni reglas
de calidad. La tabla existente se conserva. Los servicios activos de calibración se conservan.

## Validación

- Base: `origin/develop`, commit `fee2f101015ef50d3412248e5c478e02d5ca7b35`.
- Prueba previa: `CalibrationCascadeWorkerTest`, cuatro casos aprobados.
- compile: aprobado.
- focused: aprobado.
- verify: aprobado.
- coverage: aprobado.
- Estado: Verificación local aprobada; pendiente de commit y revisión/PR.
- Sin commit ni push; la validación de esta limpieza no acredita la cascada funcional completa.
