# Evaluador — preparación del conteo de calibración #7804

Fecha: 2026-10-11. US #4996, tarea #7804. Estado: preparación parcial en feature,
gate aprobado. No implica cierre de la tarea ni activación de la compuerta.

## Decisión y alcance

Se prepara la consulta de pendientes de un curso para sumar los intentos de calibración
en `QUEUED` y `RUNNING` a los diferidos sin nota. Un intento que aparece en ambas colas
se cuenta una sola vez. El curso de calibración se obtiene de la asignación del desafío.
La fecha más antigua se calcula sobre ambas colas. Se excluyen intentos con nota publicada.

La decisión fue confirmada por el responsable del evaluador en el mensaje de pendientes
recibido el 2026-10-11, punto 5, y el usuario autorizó preparar el trabajo en
`feature/evaluador-conteo-calibracion`, desde `develop` `95262131` (PR #131 integrado).
La descripción vigente de #7804 en Taiga indica que no cambia el contrato del endpoint.

Solo se cambia la lectura de `PendingEvaluationCountAdapter`, se aclara el comentario del
servicio y se amplía `CoursePendingEvaluationCountIT`. No hay cambios de esquema,
contratos YAML, configuración, mensajes, worker ni nuevas dependencias.

## Dependencias pendientes

- La compuerta `llm.evaluations.calibration-gate-enabled` permanece apagada.
- El worker todavía marca `RUNNING`, pero no evalúa ni completa esas filas. Su finalización
  corresponde al responsable del evaluador. #7804 no debe cerrarse hasta resolverlo.
  Una fila en `RUNNING` cuenta porque el intento sigue sin nota; al existir el cierre pasará a
  `COMPLETED` o `FAILED`, que no cuentan.
- La cola solo recibe intentos que traen el desafío. El `ATTEMPT_CLOSED` que Tema 05 publica por
  defecto no lo incluye (su formato ampliado está apagado), así que hoy la cola queda vacía.
- No hay un camino acordado para reprocesar un intento que agotó sus reintentos: Tema 05 admite
  un solo `ATTEMPT_CLOSED` por intento y no lo reenvía. Revisado en su rama `develop` el
  2026-10-11, en lectura.
- El conteo excluye una nota ya publicada sin limpiar filas; no implementa recuperación
  ni reprocesamiento de la cola.
- El acuerdo escrito y la implementación del cierre en Cursos (#5018) siguen pendientes.
- Taiga se consulta solo para leer: no se modifican tareas, estados, asignaciones ni comentarios.

## Verificación

Ejecutado desde la raíz con JDK 21 y `mvnw.cmd`, en
`feature/evaluador-conteo-calibracion`, HEAD `95262131` más cambios sin commit:

- Baseline Checkstyle/PMD presente. `git diff --check` aprobado.
- `./mvnw clean compile`: `BUILD SUCCESS`, ocho módulos.
- `./mvnw test -Dtest=PendingEvaluationCountServiceTest,PendingEvaluationAuthorizationTest,GatewayIdentitySupportTest -Dsurefire.failIfNoSpecifiedTests=false`:
  15 casos, cero fallos, errores u omisiones.
- `./mvnw test-compile failsafe:integration-test failsafe:verify -Dit.test=CoursePendingEvaluationCountIT -Dfailsafe.failIfNoSpecifiedTests=false`:
  13 integraciones con PostgreSQL real, cero fallos, errores u omisiones. Cubren
  consulta y permisos existentes, estados de calibración, deduplicación, fechas,
  aislamiento por curso y publicación de una nota sin modificar las filas de las colas.
- `./mvnw verify`: `BUILD SUCCESS`, ocho módulos; 3826 unitarias del módulo principal
  sin fallos ni errores, con 11 omisiones; 588 integraciones sin fallos ni errores,
  con 2 omisiones. Los 13 casos del conteo volvieron a aprobar dentro de la suite.
  Checkstyle y PMD sin infracciones; el gate de cobertura aprobó.
  Finalizó el 2026-10-11 a las 06:07:51, hora de Argentina.
- `./mvnw jacoco:report`: `BUILD SUCCESS`; instrucciones 96,28 %, líneas 96,07 %,
  ramas 86,19 %. El umbral obligatorio de instrucciones es 90 %.

Surefire informó el cierre de una JVM que no salió dentro de 30 segundos después
de `System.exit(0)`. `verify` terminó con código 0 y `BUILD SUCCESS`; los reportes
registran cero fallos y errores. No se cambiaron pruebas ni reglas para pasar el gate.

Logs ignorados en `app/target`: `evaluator-7804-unit.log`, `evaluator-7804-it.log`,
`evaluator-7804-verify.log` y `evaluator-7804-jacoco.log`. La compilación limpia quedó
en `llm-7804-clean-compile.log`, directorio temporal del usuario.

Javadoc no se repitió: sigue pendiente resolver el fallo ya detectado en `develop`
en `ModerationCorpusService.java:151`; no se modifica ese componente de otro equipo
ni se marca el checkbox de Javadoc como aprobado para esta entrega.

No se realizó una prueba de carga. El cambio no agrega procesos, llamadas a modelos ni
escrituras de producción; amplía una consulta de lectura. La compuerta conserva su
valor apagado. La actualización final de esta evidencia es solo Markdown y no requiere
repetir Maven.
