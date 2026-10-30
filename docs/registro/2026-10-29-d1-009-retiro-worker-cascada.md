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
- Estado del retiro: incorporado en la rama `fix/d1-009-cascade-worker` y presentado en la
  [PR #353](https://github.com/2026-P4-BE/tpi-llm/pull/353), actualmente en revisión.
- La validación de este retiro no acredita la cascada funcional completa, que continúa pendiente.

## Protección de regresión y revisión de la PR

Seguimiento formal: [issue #359](https://github.com/2026-P4-BE/tpi-llm/issues/359).

`CalibrationWorkerEntryPointsTest` exige que los componentes de calibración llamados
`Calibration*Worker` tengan un método programado, un listener o un invocador en clases productivas.
La importación de ArchUnit excluye las pruebas, por lo que un test que invoque al worker no
satisface la regla. La regla también se prueba contra un worker huérfano y ejemplos conectados.
Sus fixtures no son componentes Spring y no incorporan workers al arranque de la aplicación.

Este control evita repetir el patrón de D1-009; no prueba por sí mismo que cualquier scheduler
implemente correctamente D-47/D-50 ni resuelve la cascada funcional pendiente.

La corrección de Javadoc cierra la etiqueta inline del parámetro `courseSectionId` en
`TutorInteractionController.Identity`, sin cambiar tipos, lógica ni contratos.

El check de GitHub Actions de la PR registró un error de facturación/límite de gasto de la cuenta.
Ese impedimento debe resolverlo la administración de GitHub; no se modifican workflows ni reglas
de calidad para sortearlo.

## Validación de las correcciones de revisión (2026-10-29)

- Se ejecutaron 15 pruebas seleccionadas de arquitectura, jerarquía y workers: cero fallos,
  cero errores y cero omisiones. Incluyen los tres casos de `CalibrationWorkerEntryPointsTest`.
- `mvn javadoc:javadoc`: BUILD SUCCESS en los 10 módulos (1 min 21 s), tras actualizar
  los artefactos locales de los módulos de esta rama. No se alteraron dependencias del proyecto.
- La primera ejecución de Javadoc usaba artefactos locales anteriores y falló por símbolos
  ausentes del SPI. La ejecución final superó ese bloqueo y el de la etiqueta inline.
- La preparación mediante `mvn install -DskipTests` se detuvo en el gate de cobertura:
  había datos de las pruebas seleccionadas, insuficientes para acreditar cobertura global.
  Ese intento no constituye una validación completa ni una regresión funcional demostrada.
- No se repitió la suite completa para estas correcciones. Los resultados de verify y cobertura
  del apartado anterior pertenecen a la validación previa del retiro, no a una nueva medición.
- Los cambios de revisión siguen locales, pendientes de que el autor los publique en la PR.
  El error de facturación registrado en GitHub Actions no queda resuelto por este resultado local.
