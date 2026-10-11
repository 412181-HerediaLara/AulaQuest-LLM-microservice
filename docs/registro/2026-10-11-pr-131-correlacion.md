# PR 131 — preservar correlación y evitar inyección de líneas

Fecha: 2026-10-11. Alcance: seguimiento de la revisión del PR 131, tarea #5008.

> Estado vigente: se incorporó `develop` (`35ea5c53`) sin conflictos; merge pendiente
> de commit humano. El gate completo aprobó, pero Javadoc falló en un comentario de
> moderación incorporado desde `develop`. Ver la última sección para la evidencia.

## Decisión vigente

Se pospone el alfabeto global estricto y se retira la propuesta de AsyncAPI 9.0.0.
La validación admite identificadores no vacíos ni en blanco de hasta 200 caracteres,
incluidos símbolos, espacios dentro del valor y letras no ASCII. Se conserva el identificador
original al recibir `ATTEMPT_CLOSED`, evaluar y publicar `SCORE_*`.

La defensa de ejecución rechaza controles Unicode (`Cc`) y separadores de línea/párrafo
(`Zl`, `Zp`), incluidos CR y LF, mediante un patrón precompilado. No elimina datos personales.
Esta defensa también restringe valores que antes contenían controles; no se presenta como
compatibilidad absoluta. La confirmación de formatos reales y de esta higiene con productores
y Tema 11 está pendiente. Un alfabeto adicional requiere acuerdo previo.

AsyncAPI 8.3.1 declara `minLength: 1`, `maxLength: 200` y un patrón que excluye `Cc`, `Zl` y
`Zp` en cualquier posición. No cambia la lógica Java ni restringe símbolos o letras imprimibles.
Los motivos de rechazo de ambos consumidores describen controles y longitud sin copiar el
valor recibido. Las filas antiguas del outbox que tengan correlación ausente, en blanco,
demasiado larga o con controles usan `eventId`; un valor como `intento/123` se conserva.

Se mantiene el filtrado UUID de claves del dead-letter redactado del evaluador. El envío
ordinario de material sigue conservando el cuerpo recibido. No cambian puntajes, rúbricas,
payloads ni tópicos. No hay migraciones, nuevas dependencias ni cambios a reglas de calidad.

## Verificación anterior al merge (histórica)

`git diff --check` y `./mvnw clean compile` aprobaron esta decisión; la compilación terminó
con `BUILD SUCCESS` en los ocho módulos. Las pruebas focalizadas aprobaron 253 casos,
sin fallos, errores u omisiones. El gate completo no aprobó. Las pruebas cubren formatos imprimibles,
preservación de correlación en HTTP, consumidor de intentos, outbox y productor, rechazo de
controles, material de cursos y límites de 200/201 caracteres del contrato.

`./mvnw verify` finalizó con `BUILD FAILURE`: 3504 pruebas unitarias sin fallos ni
errores, con 11 omisiones; 520 pruebas de integración con 2 fallos, 2 errores y 2
omisiones. Los problemas de integración fueron:

- `ModerationResilienceIT`: esperaba `PENDING_REVIEW`, obtuvo `PENDING`.
- `Us232RealProviderGatewayIT`: esperaba un mensaje con `timeout`, recibió
  `Se agotó el plazo de la operación TUTOR`.
- `AgentMentionMetricsIT`: falló el arranque del contenedor Kafka.
- `ShadowPersistenceIT`: `NoSuchElementException` al consultar el resultado.

No se modificaron esos componentes ni sus pruebas. La causa de estos resultados
respecto del cambio de correlación no está demostrada; hay que revisarlos después
de actualizar la base. PMD también señaló dos líneas de Javadoc demasiado largas
en `TraceContext` y `EventOutboxRelay`; se ajustaron los comentarios sin cambiar
el comportamiento. La comprobación posterior `./mvnw compile pmd:check` aprobó
en los ocho módulos, con `BUILD SUCCESS`. `./mvnw jacoco:report` también aprobó:
96,18 % de instrucciones, 95,97 % de líneas y 85,79 % de ramas. La exigencia de
instrucciones supera el 90 %, pero no compensa los errores de integración.
`git diff --check` volvió a aprobar después de las correcciones. No se debilitaron
reglas de calidad ni se omitieron pruebas. El gate completo sigue sin aprobar.

La llamada aislada inicial a `pmd:check` no resolvió el artefacto local
`llm-provider-spi`; se comprobó correctamente mediante `compile pmd:check`, que
construye los módulos del reactor. El primer intento limitado por el entorno
también falló por escritura en el caché Maven; se repitió con permiso del entorno.

Comando focalizado (en Windows, `mvnw.cmd`, con JDK 21):

```powershell
.\mvnw.cmd test '-Dtest=TraceContextTest,RequestIdAsyncApiContractTest,RequestCorrelationFilterTest,KafkaEventProducerTest,EventOutboxRelayEnvelopeTest,EventOutboxRelayPublishPendingTest,PracticeAttemptClosedListenerTest,AttemptClosedDeadLetterRedactionTest,EvaluatorTranscriptSecurityTest,AttemptEvaluationServiceTest,JustificationLeakGuardTest,CourseMaterialListenerTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```

La corrida anterior, sobre la propuesta retirada, tuvo `clean compile` aprobado y 132 pruebas
focalizadas aprobadas. Su `verify` completó 3463 unitarias sin fallos/errores y 11 omisiones,
pero se interrumpió durante integraciones al cambiar la decisión. No es evidencia de gate
completo ni valida el código vigente. Sus reportes pueden eliminarse al ejecutar `clean`.

En esa corrida, la rama estaba en `feature/evaluador-regresion-seguridad`, HEAD
`d9f83a84` más cambios sin commit. `origin/develop` avanzó a `203d477b` durante la
verificación; actualizar la base y repetir el gate todavía estaban pendientes.

## Gate aprobado después del primer merge (histórico)

El usuario guardó los cambios en `91ca2478` y autorizó incorporar `develop` a
`feature/evaluador-regresion-seguridad`. Se ejecutó `git merge --no-commit --no-ff
develop`, con `develop` y `origin/develop` en `203d477b`. El merge fue automático,
sin conflictos; no se modificaron `AGENTS.md` ni `CLAUDE.md`. La incorporación
incluye los cambios ya versionados de `develop`, sin correcciones adicionales a
componentes de otros equipos. El merge quedó sin commit y no se hizo push.

Verificaciones desde la raíz, con JDK 21 y `mvnw.cmd` en Windows:

- Baseline Checkstyle/PMD presente en `.code_quality` y `pom.xml`.
- `git diff --check` y `git diff --cached --check`: aprobados.
- `./mvnw clean compile`: `BUILD SUCCESS` en ocho módulos.
- El comando focalizado anterior: 254 casos, cero fallos, errores u omisiones.
- `./mvnw verify`: `BUILD SUCCESS` en ocho módulos; 3574 unitarias del módulo
  principal sin fallos ni errores, con 11 omisiones; 529 integraciones sin fallos
  ni errores, con 2 omisiones. Checkstyle y PMD: cero infracciones. La comprobación
  de cobertura del gate también aprobó. Finalizó el 2026-10-11 a las 03:35:48,
  hora de Argentina.
- `./mvnw jacoco:report`: `BUILD SUCCESS`; instrucciones 96,19 %, líneas 95,99 %,
  ramas 85,94 %. El umbral exigido de instrucciones es 90 %.

Las cuatro pruebas de integración que habían fallado antes del merge aprobaron:
`AgentMentionMetricsIT`, `ShadowPersistenceIT`, `Us232RealProviderGatewayIT` y
`ModerationResilienceIT`. Esto valida el resultado combinado; no demuestra por
sí solo la causa de cada fallo anterior.

Logs ignorados: `app/target/pr-131-merge-focal.log`,
`app/target/pr-131-merge-verify.log` y `app/target/pr-131-merge-jacoco.log`.
El log de compilación limpia quedó en el directorio temporal del usuario como
`llm-pr131-merge-clean-compile.log`. La actualización de este registro se hizo
después del gate y no altera código, contratos ni reglas de calidad.

## Resolución del P1 sobre develop 871dc248

El primer merge quedó confirmado en `84e67687` y su registro en `226eecfa`. Después se
incorporó `develop` (`871dc248`, PR #120) mediante `git merge --no-commit --no-ff develop`.
No hubo conflictos ni cambios en `AGENTS.md` o `CLAUDE.md`. El usuario confirmó el nuevo
merge en `d9b95745`; las correcciones P1 permanecen sin commit.

Según la decisión recibida, AsyncAPI pasa de 8.3.0 a 8.3.1 y declara las categorías que
la ejecución ya rechazaba. No modifica mensajes, payloads, tópicos ni comportamiento.
`RequestIdAsyncApiContractTest` comprueba formatos imprimibles, 200/201 caracteres y
todos los controles Cc, Zl y Zp al principio, medio y final. Usa búsqueda del patrón,
como requiere un schema, para detectar también controles al final del identificador.

El aviso a Tema 05, Cursos y Tema 11 está pendiente antes del despliegue y lo gestiona
el responsable de la coordinación. No bloquea el merge según la decisión recibida.
No se modifica `verify.yml`: el gate para este PR a `develop` se acredita con la corrida
local completa y la revisión. Los avisos rechazados siguen sin un procedimiento acordado
de detección y reenvío con Tema 05.

Verificación desde la raíz con JDK 21, sobre `d9b95745` más los cambios P1 sin commit:

- Baseline Checkstyle/PMD presente y `git diff --check` aprobado.
- `./mvnw clean compile`: `BUILD SUCCESS`, ocho módulos.
- Comando focalizado anterior: 458 casos, sin fallos, errores u omisiones. De ellos,
  217 corresponden a `RequestIdAsyncApiContractTest`.
- Patrón leído del YAML comprobado además con `RegExp` de JavaScript: 209 casos
  aprobados, incluidos controles al final y formatos imprimibles.
- `./mvnw verify`: `BUILD SUCCESS`, ocho módulos; 3805 unitarias del módulo principal
  sin fallos ni errores, con 11 omisiones; 540 integraciones sin fallos ni errores,
  con 2 omisiones. Checkstyle sin infracciones; PMD y el gate de cobertura aprobados.
  Finalizó el 2026-10-11 a las 04:47:12, hora de Argentina.
- `./mvnw jacoco:report`: `BUILD SUCCESS`; instrucciones 96,21 %, líneas 96,00 %,
  ramas 86,00 %. El umbral obligatorio de instrucciones es 90 %.
- `./mvnw compile javadoc:javadoc`: `BUILD SUCCESS`, ocho módulos; finalizó
  el 2026-10-11 a las 04:48:42, hora de Argentina.

El log informa que Surefire cerró una JVM de pruebas que no salió dentro de 30 segundos
después de `System.exit(0)`. Maven terminó con código 0 y `BUILD SUCCESS`; los reportes
de pruebas registran cero fallos y errores. No se modificaron pruebas ni reglas para
obtener el resultado.

Logs ignorados: `app/target/pr-131-p1-focal.log`, `pr-131-p1-verify.log` y
`pr-131-p1-jacoco.log` en el mismo directorio. Compilación limpia:
`llm-pr131-p1-clean-compile.log` en el directorio temporal del usuario.
Javadoc: `app/target/pr-131-p1-javadoc.log`. Esta actualización posterior al gate solo
registra evidencia, sin alterar código, contrato ni reglas de calidad.

## Gate sobre develop 35ea5c53

Se incorporaron los 22 commits nuevos de `develop` mediante
`git merge --no-commit --no-ff develop` en `feature/evaluador-regresion-seguridad`,
con HEAD `dff7a1c1` y MERGE_HEAD `35ea5c53`. No hubo conflictos ni cambios en
`AGENTS.md` o `CLAUDE.md`. Las modificaciones importadas de moderación, migraciones
y laboratorio son las ya versionadas en `develop`; no se corrigieron esos componentes.
AsyncAPI conserva 8.3.1. El merge permanece pendiente de commit humano.

El primer inicio de verificación se detuvo a pedido del usuario. Después se revisó
el alcance del merge: contiene código, migraciones, configuración y tests, además
de documentación. El usuario autorizó retomar el gate sobre el resultado combinado.

Verificaciones desde la raíz con JDK 21:

- Baseline Checkstyle/PMD presente. `git diff --check` y `git diff --cached --check`
  aprobados antes y después de las pruebas.
- `./mvnw clean compile`: `BUILD SUCCESS`, ocho módulos.
- Comando focalizado anterior: 458 casos, sin fallos, errores u omisiones.
- `./mvnw verify`: `BUILD SUCCESS`, ocho módulos; 3826 unitarias del módulo principal
  sin fallos ni errores, con 11 omisiones; 583 integraciones sin fallos ni errores,
  con 2 omisiones. Las siete clases de integración nuevas del corpus de moderación
  aprobaron sus 43 casos. Checkstyle y PMD sin infracciones; gate de cobertura aprobado.
  Finalizó el 2026-10-11 a las 05:35:00, hora de Argentina.
- `./mvnw jacoco:report`: `BUILD SUCCESS`; instrucciones 96,28 %, líneas 96,07 %,
  ramas 86,17 %. La exigencia obligatoria de instrucciones es 90 %.
- `./mvnw compile javadoc:javadoc`: `BUILD FAILURE`. El error es una referencia
  no resuelta a `CorpusRuleViolation` en el comentario `@throws` de
  `ModerationCorpusService.java:151`. Ese comentario procede de `develop`, commit
  `59e71cedb`; no se modificó. Javadoc terminó el 2026-10-11 a las 05:36:21,
  hora de Argentina. El checkbox de Javadoc no debe marcarse aprobado para este merge.

Surefire volvió a informar el cierre de una JVM que no salió dentro de 30 segundos
después de `System.exit(0)`. El resultado de `verify` fue código 0 y `BUILD SUCCESS`,
con cero fallos o errores en los reportes. No se alteraron pruebas ni reglas.

Logs ignorados en `app/target`: `pr-131-develop35-focal.log`,
`pr-131-develop35-verify.log`, `pr-131-develop35-jacoco.log` y
`pr-131-develop35-javadoc.log`. Compilación limpia:
`llm-pr131-develop35-clean-compile.log` en el directorio temporal del usuario.

Esta actualización solo registra evidencia y no requiere repetir Maven. Las
observaciones posteriores de la revisión sobre identificadores en blanco, longitud
en code points y otros casos de Unicode no se implementaron en este merge.
