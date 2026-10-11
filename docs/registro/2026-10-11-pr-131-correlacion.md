# PR 131 — preservar correlación y evitar inyección de líneas

Fecha: 2026-10-11. Alcance: seguimiento de la revisión del PR 131, tarea #5008.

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

AsyncAPI conserva la versión 8.2.0 y declara `minLength: 1` y `maxLength: 200`, sin `pattern`.
Los motivos de rechazo de ambos consumidores describen controles y longitud sin copiar el
valor recibido. Las filas antiguas del outbox que tengan correlación ausente, en blanco,
demasiado larga o con controles usan `eventId`; un valor como `intento/123` se conserva.

Se mantiene el filtrado UUID de claves del dead-letter redactado del evaluador. El envío
ordinario de material sigue conservando el cuerpo recibido. No cambian puntajes, rúbricas,
payloads ni tópicos. No hay migraciones, nuevas dependencias ni cambios a reglas de calidad.

## Verificación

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

La rama sigue en `feature/evaluador-regresion-seguridad`, HEAD `d9f83a84` más cambios sin commit.
`origin/develop` avanzó a `203d477b` durante la verificación. La actualización sigue
pendiente; hay que repetir el gate sobre la base
actualizada antes de declarar listo el PR.
