# Economía durable — matriz y evidencia para revisión Draft

## Corte y alcance de la validación

Cierre local del 15/10/2026, con baseline integrado y merge-base remoto
`74c719b583a7b36ed1662ebb327e231cbda133b1` (#182, #184 y #186).
Cabeza de código verificada: `041e084ea0686dde7e3b1eb896207e4273d53445`.
El código Java, tests, SQL, POM y reglas de calidad son idénticos a `bcc57ed315dfa6bf4ef13fac9c6c82e081163c03`;
los commits de este cierre actualizan documentación. No se atribuyen pruebas de otra rama a esta.

La [arquitectura canónica](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
y el [contrato técnico del incremento](economia-durable.md) describen los mecanismos.
Esta matriz es la fuente de resultados; el [runbook](runbook-ai-gateway.md) cubre diagnóstico.
Se prepara una revisión Draft: **verify no está aprobado y no se declara listo para merge o despliegue**.

## Resultados finales reproducidos

| Comando / conjunto | Resultado real |
|---|---|
| git diff --check | Aprobado; solo documentación en el cierre |
| clean compile desde raíz | Aprobado |
| verify completo desde raíz | **Falló**: 5.477 casos unitarios, 1 fallo, 0 errores, 14 omitidos |
| Desglose unitario de verify | app 5.438 / 1 fallo / 13 omitidos; provider-fake 26 aprobados; provider-onnx-local 13 / 1 omitido |
| Selección final unitaria + esquema | 34 aprobados, cero fallos, errores u omisiones |
| Desglose de selección | 29 de admisión, executor, accounting y scope; 5 de FlywaySchemaTest/V1IsolatedSchemaTest |
| Suite completa Failsafe con integration=true | **BUILD SUCCESS, exit 0: 1.039 casos, 1.037 aprobados, 2 omitidos, 0 fallos/errores** |
| Subconjunto económico PostgreSQL | 50 aprobados: EconomicLedgerIT 31, GatewayPhysicalAccountingIT 18, GatewayEconomicUpgradeIT 1 |
| Subconjunto de compatibilidad #182/#186 | 16 aprobados: VaultSecretStoreIT 3, CourseProviderModelsIT 4, CredentialFlowIT 2, ProviderCredentialAdminIT 3, ProviderCredentialVaultSchemaIT 4 |
| Checkstyle y PMD | Aprobados en los diez módulos, con test-compile previo; sin modificar reglas |
| jacoco:report + jacoco:check@check de app | Aprobados; 2.087 clases analizadas, umbral 90 % intacto |
| Instrucciones de app | **93,48 %: 155.535 / 166.388** |
| Líneas de app | 93,69 %: 30.019 / 32.040 |
| Ramas de app | 81,55 %: 9.500 / 11.650; no se presenta como cobertura de instrucciones |

La suite IT se repitió **completa y en una única invocación**, después de las correcciones históricas
de referencias de migración. Estos resultados no son un consolidado de intentos distintos.
Los subconjuntos de 50 y 16 están incluidos en los 1.039; no deben sumarse al total.
Las dos omisiones IT son de RagQualityCalibrationIT por ausencia de `LLM_ONNX_LOCAL_MODEL_PATH`.
No se agregaron omisiones ni se deshabilitaron pruebas. Los proveedores y datos económicos son
sintéticos; Docker, PostgreSQL/Flyway y conexiones independientes fueron reales. No hubo llamadas
comerciales, claves reales, escrituras en producción ni cambios de infraestructura compartida.

### Reproducción desde la raíz de la feature

~~~powershell
git diff --check
.\mvnw.cmd clean compile
.\mvnw.cmd verify
.\mvnw.cmd -pl app -am test '-Dtest=GatewayEconomicAdmissionFailureTest,GatewayPhysicalAccountingTest,GatewayEconomicExecutorTest,AiCallScopeTest,FlywaySchemaTest,V1IsolatedSchemaTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dintegration=true' checkstyle:check pmd:check jacoco:prepare-agent-integration@prepare-agent-integration failsafe:integration-test failsafe:verify
.\mvnw.cmd test-compile checkstyle:check pmd:check
.\mvnw.cmd jacoco:report
.\mvnw.cmd -pl app jacoco:check@check
~~~

Los goals explícitos de Failsafe permiten comprobar todos los IT cuando verify se detiene en
Surefire. **No sustituyen un verify aprobado**. test-compile resuelve primero los fixtures del
reactor para los controles estáticos. No se agregaron dependencias o reglas aisladas.
No se ejecutó Javadoc: no se marca su casilla en la plantilla de PR.

## Fallo conocido de verify: Bash en Windows

RagAlertsPromtoolTest usa ProcessBuilder con `bash` y una ruta Windows al script. El proceso
Java resuelve Bash de WSL y recibe una ruta que ese entorno no reconoce: salida 127. El test
y `scripts/validate-rag-alerts.sh` son byte a byte iguales al merge-base remoto; no invocan
el código económico del Gateway. Su diff frente a develop está vacío.

Se intentó el **test real desde Git Bash**, usando JAVA_HOME Windows y Wrapper nativo:

~~~powershell
& 'C:\Program Files\Git\bin\bash.exe' -c 'export JAVA_HOME="$(cygpath -w "$JAVA_HOME")"; export MSYS_NO_PATHCONV=1; cmd.exe /c "mvnw.cmd -pl app -am test -Dtest=RagAlertsPromtoolTest -Dsurefire.failIfNoSpecifiedTests=false"'
~~~

También falló con salida 127/ruta inexistente en el proceso hijo. Eso demuestra que cambiar
solo el shell padre no resuelve la selección de Bash realizada desde Java. No se modificaron
PATH global, scripts, tests ni configuración del repositorio.

La validación explícita del mismo script con Git Bash sí pasó, salida 0:

~~~powershell
$env:MSYS_NO_PATHCONV = '1'
& 'C:\Program Files\Git\bin\bash.exe' './scripts/validate-rag-alerts.sh'
~~~

Ese comando sirve como diagnóstico, **no convierte el test fallido en aprobado**. Se preservan
logs/XML y la comparación del test/script. La evidencia sitúa este fallo en el entorno de
invocación, externo al delta económico. Su corrección pertenece al dueño del test/entorno RAG.
No se promete que CI remoto lo ejecute: el verify.yml inspeccionado filtra main/release y no
develop; la configuración compartida queda fuera de este incremento.

## Aviso de cierre del fork de integración

Failsafe produjo BUILD SUCCESS y resumen sin fallos, pero emitió el aviso de matar el fork
30 segundos después de System.exit(0). El dump nuevo es
`2026-10-15T19-32-36_215-jvmRun1.dump`. En él:

- main espera ApplicationShutdownHooks.runHooks y Thread.join.
- SpringApplicationShutdownHook espera CountDownLatch en DefaultLifecycleProcessor.stopBeans.
- Hilos scheduling esperan conexiones Hikari dentro de RagIngestionObservationWorker y
  RagIngestionJobWorker/RagIngestionFailureReporter.

La captura prueba la espera observada, **no identifica por sí sola toda la causa raíz** ni
acredita cierre limpio de la JVM. No se modifican workers RAG ni se reduce el timeout de pruebas.
Se conserva dump/dumpstream junto a evidencia local; el diagnóstico completo de lifecycle se
coordina con sus responsables. El resultado de los casos y este aviso se informan por separado.

## Esquema combinado y migraciones

| Versión propia | Evidencia y propósito |
|---|---|
| V142 | Ledger, claims, fencing e identidad física canónica en ai_call_log |
| V143 | Reconciliación de precio desconocido, snapshot estable e idempotencia |
| V144 | Pareja credential_id/credential_scope e inmutabilidad de atribución |

FlywaySchemaTest y V1IsolatedSchemaTest verifican dos bases limpias y sus versiones,
checksums y huellas. GatewayEconomicUpgradeIT migra desde **V140** con datos de consumo,
configuración por curso y credenciales; comprueba conservación de datos, constraints y
checksums de V138/V139/V140. Las tres migraciones propias se aplican en PostgreSQL real.
No se importó V97 de #7903 ni se alteraron migraciones integradas de Picco/Moderación.

En la inspección remota final, #187 (9093b885) propone V141; #181 y #189 no aportan
migraciones. No se observó otra V142/V143/V144. #181 modifica GatewayExecutor, GatewayBudget
y ProviderBreakers: coordinar su futura integración con Moderación, sin importar sus cambios
a este Draft ni presumir compatibilidad de un código todavía no integrado. **El orden de integración/aplicación debe coordinarse**: si se aplica V142+
antes de incorporar V141, esta última llegará fuera de orden. No usar repair/out-of-order ni
editar SQL ya aplicado para ocultarlo. Se deja V141 libre, sin modificar la PR ajena.
Bases experimentales que aplicaron numeraciones anteriores requieren base descartable limpia
o un plan expresamente acordado; este cierre no migra entornos compartidos ni producción.

## Matriz de invariantes y ubicación de pruebas

| Garantía / escenario | Prueba | Motor | Evidencia |
|---|---|---|---|
| Cuenta alumno/curso e identidad ambigua | EconomicModelsTest | JUnit puro | Ejecutada |
| Tarifa ausente, importes inválidos y huella | EconomicModelsTest | JUnit puro | Ejecutada |
| Uso reportado, estimado, desconocido y parcial | EconomicModelsTest + ProviderUsageContract | SDK simulado | Ejecutada |
| Refinar reporte parcial, conservar usage y rechazar contradicciones | PhysicalEvidenceRefinementTest | JUnit puro | Ejecutada |
| Precio ausente distinto de cero conocido | EconomicModelsTest | JUnit puro | Ejecutada |
| Defaults de ambos flags apagados | GatewayEconomicExecutorTest | Contexto Spring mínimo | Ejecutada |
| DB rechaza preparación: cero callbacks | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada, sin garantía SQL |
| Replay: cero callbacks adicionales | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada, sin garantía concurrente |
| Error al guardar uso: no confirmar | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada |
| INVALID conserva uso físico, sin cargo | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada |
| Timeout y cancelación retienen incertidumbre | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada |
| Respuesta tardía conserva uso sin confirmar | GatewayEconomicExecutorTest | Reloj controlado | Ejecutada |
| A→B→C comparte reserva y confirma C | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada, sin garantía SQL |
| SDK normaliza errores y respeta retries | Tres ProviderAdapterNormalizationTest | SDK simulado | Ejecutada |
| SDK usage y runtime no descartan conteos | Tres ProviderAdapterUsageTest + LangChain4jModelAdapterTest | SDK simulado | Ejecutada |
| Última unidad, dos instancias y claves repetidas | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Reclamación expirada y fencing del dueño anterior | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Autorización única e intento concurrente | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| A→B→C: tres hechos físicos, un débito | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Crash HELD versus crash EXPOSED | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Evidencia tardía y reconciliación idempotente | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Falla después de INSERT: rollback completo | EconomicLedgerIT | PostgreSQL + failpoint JDBC | Aprobado |
| Corte append-only y transacción ambiental | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Cuenta curso protege asignaciones de alumno | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; política solo sintética |
| Observación física sin pagador y sin bypass del claim | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Recuperación sin starvation por UNKNOWN | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Conciliar precio UNKNOWN sin otro cargo y con replay concurrente | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Contención de lock con timeout transaccional y sin reserva | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Precio aplicado trazable e identidad inmutable | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Fallos de conexión en cada comando, consulta y commit | EconomicPersistenceFailureTest | Mockito + transaction manager | 15 casos aprobados; no sustituyen IT |
| Fingerprint distinto antes/después de expiración | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; no renueva comando ajeno |
| Misma clave cambia de cuenta/cohorte | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; identidad global inmutable |
| Confirmación y liberación repetidas concurrentemente | EconomicLedgerIT | Dos conexiones PostgreSQL | Aprobado; un evento/cargo, ningún crédito duplicado |
| Recuperación contra confirmación con claim vencido | EconomicLedgerIT | Dos conexiones PostgreSQL | Aprobado para HELD y EXPOSED |
| Retry explícito y evidencia tardía durante failover | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; nuevo hecho físico, misma operación lógica |
| Se pierde respuesta después de commit real | EconomicLedgerIT | PostgreSQL + failpoint del transaction manager | Aprobado; exposición durable, sin otro permiso |
| Rechazos por comando/motivo sin datos de usuario | GatewayEconomicExecutorTest | Mockito + Micrometer | 4 regresiones nuevas aprobadas |
| Múltiples instancias del presupuesto operativo estricto | G177/F5 | Sin implementación paralela | Bloqueado por acuerdo de autoridad |
| Identidad autenticada desde Tutor/otros módulos | Integración funcional futura | HTTP + PostgreSQL | Fuera de esta conexión interna |
| NO_AI/UNKNOWN y política de pagadores | Integración/política futura | Contrato aprobado | No se presume una decisión |
| Cola legacy saturada | AiCallLogWriter anterior | Regresión existente | Con observación activa escribe síncrono y suprime el writer del mismo intento; flag apagado conserva legacy |
| Compatibilidad integrada con #182/#186 | GatewayEconomicUpgradeIT y suites de credenciales/curso | Baseline 74c719b5, V142–V144 | Esquema limpio y upgrade probados; Vault/selección ajenos intactos |

Los tests con mocks verifican orden, fallos y ausencia de callbacks. No prueban atomicidad,
ausencia de doble cargo entre instancias ni aplicación real de Flyway. Esas garantías exigen
los IT. EconomicLedgerIT ejecutó 31 escenarios en un contenedor propio pgvector/pgvector:pg16,
con Flyway completo y adapters/conexiones independientes. La prueba no se conecta al servidor.
No acredita el piso de asignaciones del servicio administrador ni integración funcional ajena.

## Matriz del recorrido físico conectado

Todas las filas siguientes pertenecen a GatewayPhysicalAccountingIT y utilizan PostgreSQL/Flyway
reales. Los proveedores y ProviderSecretStorePort se simulan; no simulan la atomicidad SQL.

| Escenario | Invariante demostrada |
|---|---|
| Credencial COURSE, curso propagado y snapshot | Una fila canónica; tokens reportados, precio con origen y costo calculado; cero llamadas al writer legacy |
| GLOBAL y cero reportado | Cero real se distingue de ausencia; precio desconocido conserva NULL |
| Uso ausente y parcial | Estimación etiquetada; no se completan conteos parciales reportados inventando tokens |
| Vault o validate falla antes del despacho | Cero intentos físicos y cero llamadas al proveedor |
| Respuesta funcional inválida | Conserva uso, cierra INVALID y no se degrada a éxito |
| Candidatos explícitos correlacionados | Tres identidades físicas, una operación, ninguna cuenta/cargo lógico |
| Timeout y respuesta tardía | Misma fila/id, TIMEOUT conservado y tokens tardíos durables |
| DB rechaza prepare | No invoca proveedor ni writer legacy |
| Commit de prepare sin acknowledgement | Fila AUTHORIZED persiste, sin otro envío ni identidad |
| Flag apagado | Cero llamadas al puerto físico; conserva el writer previo |
| Inmutabilidad/replay de credencial | La identidad comercial no puede reescribirse o reutilizarse con otro destino |
| Worker TUTOR y streaming | Conserva curso, deployment y una identidad física |
| Lote de embeddings | Una fila por llamada del adapter; tokens de lote no se multiplican por vector |
| Retry legacy explícito | Nuevo intento, mismo root, evidencia del fallo previo conservada |
| Falla guardando evidencia del proveedor | Intención durable pendiente; no se reenvía la llamada |
| Resolución de secretos después del timeout | No entra al adapter ni inventa una llamada física |
| Selector TUTOR + LangChain runtime A503→B429→C | Tres providers/deployments/credenciales reales del fixture, un root, scopes GLOBAL/COURSE/GLOBAL y ningún duplicado |
| Fallo económico durante TUTOR | STOP, sin avanzar al siguiente candidato para eludir persistencia |

GatewayEconomicUpgradeIT parte del esquema de develop a V140, crea una credencial COURSE/VAULT,
un deployment, un override TUTOR y una fila histórica con costo/uso. Aplica únicamente las tres
migraciones propias, ejecuta validate y comprueba conservación de valores, constraints de Picco,
checksums V138/V139/V140 y estado LEGACY. EconomicLedgerIT y GatewayPhysicalAccountingIT demuestran
también el arranque desde una base vacía con todo el esquema combinado.

AiCallScopeTest prueba restauración de atribución, MDC y correlación física incluso si falla
un worker reutilizado. GatewayPhysicalAccountingTest cubre flag apagado sin consultas de precio,
scope/traza ausentes, fallo de consulta de precio, replay sin autorización y costo métrico único.
GatewayEconomicAdmissionFailureTest demuestra devolución del permiso HALF_OPEN con el breaker real,
diagnóstico único y cero consultas de precio/persistencia ante traza ausente. El fallo se
reprodujo antes del fix; la misma prueba pasó después.
Estas pruebas unitarias complementan los IT; no se presentan como garantía de concurrencia.

## Lectura de las garantías y sus límites

- La concurrencia económica usa dos adapters/conexiones independientes y locks PostgreSQL;
  los tests de mocks no se presentan como garantía de última unidad o ausencia de doble cargo.
- Una operación lógica conserva un cargo y varios intentos físicos. Timeout, fallo de red y
  respuesta tardía no equivalen a consumo cero ni autorizan liberar una reserva expuesta por TTL.
- Los tests físicos demuestran orden antes del adapter, idempotencia del registro y refinamiento
  conservador, no exactamente un envío HTTP dentro de un SDK externo.
- El ledger está probado sin caller funcional conectado; no acredita piso de asignaciones del
  administrador, política monetaria aprobada o integración económica general de otros módulos.
- La regresión con flags apagados conserva el flujo legacy. Mantener ambos false es deliberado;
  el defecto de compatibilidad de request id 128/200 debe resolverse antes de activar el camino.
- G177/F5, F7 completo, tarifas, pagadores, apertura por cohorte, activación y despliegue siguen
  pendientes externos. No se completan para cerrar este Draft.

## Evidencia documental y preservación

Se añadieron once diagramas Mermaid a la arquitectura canónica. Con los existentes revisados
en runbook/contrato técnico, doce bloques se analizaron con el parser Mermaid 12.2.0 aislado
fuera del repositorio; sin errores de sintaxis. Esto no afirma renderizado visual en todos los
clientes. Se validan rutas relativas y referencias de código en los documentos del cierre.

Logs, XML Surefire/Failsafe, resumen original de verify, JaCoCo, dump, comparación de ramas,
QA documental y body Draft se conservan localmente en metadatos Git del worktree, fuera de
`target/` y del contenido versionado. No incluyen auditoría privada ni credenciales. La PR
resume resultados y enlaza estos documentos; los logs locales no se presentan como artefactos
públicos descargables del repositorio.

Los cortes históricos y sus diarios se conservan en Git hasta bcc57ed3 y en respaldos locales;
esta consolidación no borra tests ni sustituye resultados viejos por otros retroactivos.
El 96,63 % de un baseline anterior o cifras de la rama #7903 no son el gate de este incremento.
El cierre actual registra 93,48 % y un verify fallido, con todos los IT repetidos correctamente.
