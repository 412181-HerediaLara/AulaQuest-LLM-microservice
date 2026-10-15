# Economía durable — matriz y evidencia del incremento

## Validación vigente — develop 74c719b5, V142–V144

Corte: 15/10/2026. Baseline remoto confirmado:
`74c719b583a7b36ed1662ebb327e231cbda133b1`, con #182, #184 y #186.
Cabeza técnica probada: `47a015d8dfe6ec8ef4035872e04b97cc54d805d3`.
La actualización desde 2f4cf94a reaplicó 21 commits propios sin conflictos; el range-diff
conservado muestra los 21 equivalentes. Los originales siguen accesibles por referencias
locales de preservación. No se cambió #7903 ni se importó V97.

V138/V139 de Picco y V140 de Moderación permanecen intactas. V141 está propuesta por
#187 y se deja disponible. Las migraciones nuevas del Gateway son:

| Versión | Contenido |
|---|---|
| V142 | Ledger lógico, claims, fencing e identidad física canónica en ai_call_log |
| V143 | Reconciliación de precio desconocido y protección del snapshot |
| V144 | Pareja credential_id/credential_scope e inmutabilidad de la atribución |

Los tres scripts conservan exactamente el contenido del corte económico previo; cambian sus
versiones para evitar colisiones. Las bases experimentales que aplicaron las versiones
económicas anteriores no se actualizan mediante repair u out-of-order.

### Resultados de este baseline

| Comando / conjunto | Resultado real |
|---|---|
| `git diff --check` | Aprobado |
| `clean compile` desde raíz | Aprobado, 55,028 s |
| `verify` completo desde raíz, antes de corregir dos referencias exclusivamente de IT | **Falló**: 5.477 casos unitarios, un fallo, cero errores, 14 omitidos; 6 min 34 s |
| Desglose unitario de verify | app 5.438 / 1 fallo / 13 omitidos; provider-fake 26 aprobados; provider-onnx-local 13 / 1 omitido |
| Focal unitario final | 29 aprobados, cero fallos/errores/omisiones |
| FlywaySchemaTest y V1IsolatedSchemaTest, integration=true | Cinco aprobados; dos bases limpias con versiones/checksums/huellas equivalentes |
| Todos los IT con integration=true, primer intento | **Falló**: 1.039 casos, un fallo, un error y dos omitidos |
| Repetición corregida de los tres IT económicos | **50 aprobados**, cero fallos/errores/omisiones; Maven BUILD SUCCESS |
| Detalle de esa repetición | EconomicLedgerIT 31, GatewayEconomicUpgradeIT 1, GatewayPhysicalAccountingIT 18 |
| Consolidado de XML por clase + nombre de caso, después de la repetición | 1.039 únicos: 1.037 aprobados y dos omitidos, cero fallos/errores remanentes |
| Compatibilidad #182/#186, subconjunto del total | 16 aprobados: VaultSecretStoreIT 3, CourseProviderModelsIT 4, CredentialFlowIT 2, ProviderCredentialAdminIT 3, ProviderCredentialVaultSchemaIT 4 |
| Checkstyle/PMD | Aprobados en los diez módulos con test-compile previo; cero violaciones |
| `jacoco:report` y `jacoco:check@check` | Aprobados, 2.087 clases de app; reglas y umbrales intactos |
| Cobertura de instrucciones de app | **93,48 %**, 155.535 / 166.388 |
| Líneas y ramas de app | 93,69 % (30.019 / 32.040); 81,54 % (9.499 / 11.650) |

El primer intento completo tuvo dos expectativas de test desactualizadas por la renumeración:
la consulta de historial de la reconciliación seguía buscando V141 y la comparación final del
upgrade omitía V140 en uno de sus lados. Se corrigieron únicamente esas dos referencias.
Se conservaron íntegros los checks de estado, costos, inmutabilidad, conservación de datos
y checksums. La repetición de los 50 escenarios económicos pasó.

**No se repitió la suite completa de 1.039 IT después de esas dos correcciones de test.**
El consolidado combina ese intento completo con la repetición focal; no transforma su salida
Maven fallida en un gate aprobado. El último failsafe-summary contiene 50 casos, mientras que
el resumen inicial de 1.039 y sus XML fallidos se preservaron por separado.

Las dos omisiones de IT son de RagQualityCalibrationIT por ausencia de
`LLM_ONNX_LOCAL_MODEL_PATH`. Las 28 condiciones integration que se omitían por defecto en
el corte anterior se ejecutaron aquí. Los subconjuntos no se suman al total.
Los importes, cuentas y proveedores son sintéticos; PostgreSQL/Flyway y las conexiones
independientes son reales. No hubo llamadas comerciales ni migraciones productivas.

La invocación inicial aislada `checkstyle:check pmd:check` no pudo resolver el artefacto
local lab-fake-gateway de llm-platform-fixtures. Al ejecutar `test-compile` antes de los
goals estáticos, los diez módulos aprobaron; no se agregaron dependencias ni se modificó el
laboratorio. Este fallo de invocación se conserva separado del resultado final.

### Gates y diagnóstico pendientes

El fallo único de verify sigue siendo RagAlertsPromtoolTest: el proceso resuelve bash de WSL
y recibe una ruta Windows, con exit 127. El script, sin cambios en este delta, pasó en la
comprobación explícita con Git Bash del corte anterior; eso no reemplaza el verify fallido.
No se cambió RAG, el test, sus scripts ni el entorno global para forzar un resultado.

El dump del cierre previo de Failsafe ubicó la espera en el shutdown de Hikari y un worker
RAG esperando conexión; el diagnóstico completo queda en el corte anterior de esta matriz.
En el intento completo de 1.039 IT y en la repetición de 50 no se reprodujo el aviso de
cierre forzado ni se generó un nuevo dump. No se atribuye una causa definitiva ni se tocaron
pools, workers ajenos o timeouts compartidos.

Ambos flags conservan default false. Este bloque no activa cobros ni débitos F7, no modifica
selección/Vault y no introduce otra autoridad de presupuesto operativo. Siguen pendientes
G177/F5, política de pagadores/tarifas, corte histórico y coordinación de Calibración y streaming
administrativo. **La rama no se declara lista para PR: verify no está aprobado.**

### Reproducción focal del cierre

Desde la raíz del worktree, Java 21 y Docker disponibles:

~~~powershell
git diff --check
.\mvnw.cmd clean compile
.\mvnw.cmd verify
.\mvnw.cmd test-compile checkstyle:check pmd:check
.\mvnw.cmd -pl app -am test '-Dtest=GatewayEconomicAdmissionFailureTest,GatewayPhysicalAccountingTest,GatewayEconomicExecutorTest,AiCallScopeTest' '-Dsurefire.failIfNoSpecifiedTests=false' jacoco:prepare-agent-integration@prepare-agent-integration failsafe:integration-test failsafe:verify '-Dit.test=EconomicLedgerIT,GatewayEconomicUpgradeIT,GatewayPhysicalAccountingIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
.\mvnw.cmd jacoco:report
.\mvnw.cmd -pl app jacoco:check@check
~~~

Para repetir los 1.039 IT, quitar el argumento -Dit.test=... del comando focal
y añadir `-Dintegration=true`. Para los cinco unitarios de esquema, usar el selector
`-Dtest=FlywaySchemaTest,V1IsolatedSchemaTest` con `-Dintegration=true` en la fase test.
El verify fallido no se reemplaza por estos comandos. Los logs, XML, datos JaCoCo, range-diffs
y guías de ejecución se preservan localmente en el directorio administrativo de Git, fuera del
árbol versionado. La auditoría privada continúa excluida mediante info/exclude.

## Corte anterior — baseline 2f4cf94a combinado con #182

Baseline: `2f4cf94ad42f968effae4a1aecc5f56e985fd10f`. Código productivo:
`89ac1a23922b768cef1c73c358c15b1e44b2bc61`.
Las cifras siguientes corresponden exclusivamente a ese corte anterior; los resultados históricos conservados
más abajo no se usan para validar el esquema combinado.

| Control focal | Resultado |
|---|---|
| Regresión ampliada inicial Gateway/adapters/modelos | 352 casos, cero fallos, errores u omisiones; antecedente anterior al fix HALF_OPEN |
| Cierre focal tras corregir admisión temprana | 308 casos, cero fallos, errores u omisiones; no se suman a los anteriores por solapamiento |
| EconomicLedgerIT | 31 escenarios PostgreSQL reales, aprobados con V138/V139 de Picco + V140–V142 propias |
| GatewayPhysicalAccountingIT | 18 escenarios PostgreSQL reales, aprobados |
| GatewayEconomicUpgradeIT | 1 escenario de upgrade V139→V142, aprobado; preserva datos y checksums de #182 |
| Checkstyle y PMD del reactor | Cero violaciones; reglas, exclusiones y umbrales intactos |
| clean compile desde raíz | BUILD SUCCESS; targets/reportes previos preservados fuera del árbol |
| Gate completo y cobertura finales | verify falló en RagAlertsPromtoolTest; JaCoCo 93,45 % de instrucciones; detalle de cierre debajo |

El conjunto focal PostgreSQL totaliza **50 IT**, sin fallos, errores ni omisiones.
Usa tres bases descartables independientes, sin tocar el servidor ni el worktree #7903.
Se añadieron además regresiones de configuración/precio/replay y conteo de métricas al gate final.
No se utilizan proveedores comerciales, claves reales, repair ni out-of-order.

### Cierre de validación del 15/10/2026

Código productivo en `89ac1a23`; la última modificación de test es `2f977bb6`.
Ese cierre documental no alteraba el código ejecutado. La revalidación del nuevo baseline se informa aparte. Docker estuvo disponible y los IT
utilizaron PostgreSQL/Flyway reales en contenedores locales descartables.

| Gate / conjunto | Resultado comprobado |
|---|---|
| `git diff --check` y `clean compile` desde raíz | Aprobados |
| `verify` completo desde raíz | **Falló**: 5.445 casos unitarios, un fallo, cero errores y 14 omisiones preexistentes |
| Desglose de ese verify | app: 5.406 / 1 fallo / 13 omitidos; provider-fake: 26 aprobados; provider-onnx-local: 13 / 1 omitido |
| Checkstyle y PMD del reactor | Aprobados, cero violaciones; sin cambios de reglas ni exclusiones |
| Todos los IT, ejecución predeterminada | 1.035 casos: 1.005 aprobados, cero fallos/errores y 30 omitidos por condiciones existentes |
| IT opt-in con `-Dintegration=true` | 28 aprobados, cero omisiones; son parte de los 1.035, no casos adicionales |
| Consolidado IT por clase + nombre de caso | **1.033 aprobados, dos omitidos**, cero fallos/errores entre 1.035 casos únicos |
| FlywaySchemaTest y V1IsolatedSchemaTest con integration=true | Cinco aprobados, sin omisiones |
| Subconjunto económico PostgreSQL | 50 aprobados: ledger 31, recorrido físico 18, upgrade 1 |
| Subconjunto de compatibilidad #182 | 13 aprobados: VaultSecretStoreIT 3, CourseProviderModelsIT 1, CredentialFlowIT 2, ProviderCredentialAdminIT 3, ProviderCredentialVaultSchemaIT 4 |
| `jacoco:report` y `jacoco:check@check` finales | Aprobados; 2.082 clases analizadas; requisito vigente intacto |
| Cobertura de instrucciones de app | **93,45 %**: 154.971 cubiertas / 165.835 totales |
| Cobertura de líneas y ramas de app | 93,67 % (29.898 / 31.920); 81,46 % (9.458 / 11.610), respectivamente |

Las dos omisiones IT restantes son de RagQualityCalibrationIT: falta
`LLM_ONNX_LOCAL_MODEL_PATH`. Las otras 28 condiciones se ejecutaron expresamente en el bloque
opt-in. No se añadieron omisiones, exclusiones ni proveedores facturables.
Los subconjuntos económicos y #182 se solapan con el total y no deben sumarse.
El 96,63 % previo pertenece a un baseline menor: no es la cobertura del código combinado.

El primer bloque opt-in detectó la expectativa histórica de FlywaySchemaTest que terminaba en
V137. Se actualizó únicamente la lista esperada hasta V142, incluidas V138/V139 ya integradas;
se conservaron las verificaciones de checksums, huellas de dos bases limpias y huecos intencionales.
La repetición completa de los dos tests Flyway y los 28 IT opt-in pasó.

#### Gate que impide declarar lista la PR

El fallo único de verify es RagAlertsPromtoolTest: invoca `bash` con la ruta Windows del script.
En este equipo resuelve a `C:\Windows\system32\bash.exe` y termina con 127.
La ejecución explícita del mismo script mediante Git Bash pasó (exit 0), con
`MSYS_NO_PATHCONV=1` limitado al proceso. Esto diagnostica el entorno; **no convierte verify
en aprobado**. No se modificaron RAG, el test ni sus scripts, ni se deshabilitó la prueba.

Failsafe terminó con BUILD SUCCESS y exit 0, pero el run predeterminado emitió un aviso de
cierre forzado del fork tras 30 segundos. El dump `2026-10-15T14-20-48_168-jvmRun1.dump`
muestra el hilo principal esperando ApplicationShutdownHooks y el shutdown hook de Spring
esperando ThreadPoolExecutor.awaitTermination dentro de HikariPool.shutdown/HikariDataSource.close.
Un worker scheduling-1 esperaba conexión Hikari durante RagIngestionFailureReporter /
RagIngestionJobWorker. Este dump permite ubicar la espera, sin atribuir una causa definitiva.
No se alteraron pools, workers ajenos ni timeouts de infraestructura para ocultarla.

Se preservaron los logs, XML de Surefire/Failsafe predeterminados y opt-in, JaCoCo y el dump
en el directorio administrativo local de Git del worktree, fuera de los archivos versionados.
El resumen Failsafe del último selector contiene solo 28 casos; el consolidado usa los XML por
identidad, preservando por separado el resumen de los 1.035 originales.
La rama conserva ambos flags apagados y no se declara lista para PR mientras verify siga rojo.

### Matriz nueva del recorrido físico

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

GatewayEconomicUpgradeIT parte del esquema de develop a V139, crea una credencial COURSE/VAULT,
un deployment, un override TUTOR y una fila histórica con costo/uso. Aplica únicamente las tres
migraciones propias, ejecuta validate y comprueba conservación de valores, constraints de Picco,
checksums V138/V139 y estado LEGACY. EconomicLedgerIT y GatewayPhysicalAccountingIT demuestran
también el arranque desde una base vacía con todo el esquema combinado.

AiCallScopeTest prueba restauración de atribución, MDC y correlación física incluso si falla
un worker reutilizado. GatewayPhysicalAccountingTest cubre flag apagado sin consultas de precio,
scope/traza ausentes, fallo de consulta de precio, replay sin autorización y costo métrico único.
GatewayEconomicAdmissionFailureTest demuestra devolución del permiso HALF_OPEN con el breaker real,
diagnóstico único y cero consultas de precio/persistencia ante traza ausente. El fallo se
reprodujo antes del fix; la misma prueba pasó después.
Estas pruebas unitarias complementan los IT; no se presentan como garantía de concurrencia.

### Reproducción del bloque integrado

Desde la raíz del worktree, Java 21 y Docker accesible:

~~~powershell
git diff --check
.\mvnw.cmd clean compile
.\mvnw.cmd verify
.\mvnw.cmd -pl app -am test '-Dtest=GatewayEconomicAdmissionFailureTest,GatewayPhysicalAccountingTest,GatewayEconomicExecutorTest,AiCallScopeTest' '-Dsurefire.failIfNoSpecifiedTests=false' checkstyle:check pmd:check jacoco:prepare-agent-integration@prepare-agent-integration failsafe:integration-test failsafe:verify
.\mvnw.cmd jacoco:report
.\mvnw.cmd -pl app jacoco:check@check
~~~

El comando adicional ejecuta todos los IT y recompila el reactor antes de Failsafe. Se utiliza
cuando el verify se detiene en unitarios; no equivale a un verify aprobado ni omite sus fallos.
Para aislar los 50 IT económicos se puede añadir el selector
`-Dit.test=EconomicLedgerIT,GatewayEconomicUpgradeIT,GatewayPhysicalAccountingIT` a ese comando.
No usar goals de Failsafe aislados contra SNAPSHOT antiguos instalados en .m2.

Para repetir las condiciones opt-in y la comprobación de esquema desde la raíz:

~~~powershell
.\mvnw.cmd -pl app -am test '-Dtest=FlywaySchemaTest,V1IsolatedSchemaTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dintegration=true' jacoco:prepare-agent-integration@prepare-agent-integration failsafe:integration-test failsafe:verify '-Dit.test=CalibrationCharacterizationIT,CalibrationHierarchyIT,CalibrationRebaseExpirationIT,V102MigrationIT,V103MigrationIT,V45MigrationIT,V70MigrationIT,V75MigrationIT,V76MigrationIT,V77MigrationIT,V79MigrationIT,V80MigrationIT,V99ToV116UpgradeIT,VersionedSkillsIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
.\mvnw.cmd jacoco:report
.\mvnw.cmd -pl app jacoco:check@check
~~~

## Antecedentes anteriores a integrar develop

Los estados de colisión V138/V139, falta de conexión física y cobertura indicados desde aquí
pertenecen exclusivamente al corte histórico previo. El bloque vigente de arriba los reemplaza.


Corte local: 15/10/2026. Base de creación: 310ff4be2d30cd070737dbab09a4f32f529a8d05.
Remoto inicial: 243c8c4e6723b2e42f0813e8486629e998cfd63c. Revalidación final:
2f4cf94ad42f968effae4a1aecc5f56e985fd10f, con #182 integrada. Ninguno se mezcló en la feature.
Las V138/V139 económicas probadas son borradores locales ahora en colisión con #182; los
resultados no demuestran compatibilidad del esquema combinado.
Esta evidencia corresponde a la rama de implementación, no a una release ni a producción.
El [diseño e invariantes](economia-durable.md) delimita el comportamiento implementado.

## Matriz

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
| Cola legacy saturada | AiCallLogWriter anterior | Regresión existente | El nuevo núcleo escribe síncrono; no se migra aún el caller legacy |
| Compatibilidad integrada con #182 | Integración acordada | Baseline 2f4cf94a | Bloqueada: merge reciente y colisión V138/V139; no se copia su implementación |

Los tests con mocks verifican orden, fallos y ausencia de callbacks. No prueban atomicidad,
ausencia de doble cargo entre instancias ni aplicación real de Flyway. Esas garantías exigen
los IT. EconomicLedgerIT ejecutó 31 escenarios en un contenedor propio pgvector/pgvector:pg16,
con Flyway completo y adapters/conexiones independientes. La prueba no se conecta al servidor.
No acredita el piso de asignaciones del servicio administrador ni integración funcional ajena.

## Ejecución reproducible local

Desde la raíz, Java 21 y dependencias locales habituales del repositorio:

~~~powershell
.\mvnw.cmd compile
.\mvnw.cmd -pl app -am test '-Dtest=EconomicModelsTest,PhysicalEvidenceRefinementTest,GatewayEconomicExecutorTest,EconomicPersistenceFailureTest,*ProviderAdapterUsageTest,*ProviderAdapterNormalizationTest,LangChain4jModelAdapterTest,DemoProviderAliasesConfigurationTest' '-Dsurefire.failIfNoSpecifiedTests=false'
.\mvnw.cmd verify
.\mvnw.cmd jacoco:report
git diff --check
~~~

Para aislar la prueba económica real, con Docker accesible:

~~~powershell
.\mvnw.cmd -pl app -am test '-Dtest=EconomicLedgerIT,EconomicPersistenceFailureTest,EconomicModelsTest,PhysicalEvidenceRefinementTest,GatewayEconomicExecutorTest' '-Dsurefire.failIfNoSpecifiedTests=false'
~~~

El comando focal selecciona expresamente el núcleo: no sustituye verify completo. La ejecución
actual conserva target y reportes anteriores por la restricción de preservación, sin clean.
Antes del verify se archiva jacoco.exec para medir únicamente esa ejecución.
No activar variables de smoke comercial, no usar claves reales ni ejecutar las migraciones en
una base compartida o en producción. Los fixtures usan contenedores y datos sintéticos.

## Estado de gates

El cierre de esta ejecución figura más abajo. Un verify fallido o una cobertura menor al
90% impiden declarar el incremento listo. Los umbrales y las reglas no se modifican.


### Particularidades del entorno Windows

El verify completo encontró RagAlertsPromtoolTest con salida 127: el ProcessBuilder invoca
Bash de Windows/WSL con una ruta Windows que no puede abrir. El script real pasó al invocarlo
explícitamente con Git Bash y MSYS_NO_PATHCONV=1; esa selección no se propagó a la invocación
Java de la segunda ejecución completa. No se modificó RAG, su test, el script ni las reglas.

Para ejecutar los IT por separado, hay que incluir una fase que compile el reactor. Invocar
solo goals directos de Failsafe con -am puede cargar los SNAPSHOT de .m2 en vez de las clases
actuales. Eso ocurrió en una ejecución diagnóstica, preservada y descartada como evidencia de
regresión: javap confirmó que el SPI instalado carecía de reportedUsage(). No se instaló el
SNAPSHOT de esta feature en el repositorio local compartido.

La ejecución válida combina el test focal del ejecutor, los gates estáticos y todos los IT:

~~~powershell
.\mvnw.cmd -pl app -am test '-Dtest=GatewayEconomicExecutorTest' '-Dsurefire.failIfNoSpecifiedTests=false' checkstyle:check pmd:check jacoco:prepare-agent-integration@prepare-agent-integration failsafe:integration-test failsafe:verify
.\mvnw.cmd jacoco:report
.\mvnw.cmd -pl app jacoco:check@check
~~~

El selector limita únicamente los unitarios de esta ejecución adicional. Los unitarios completos
ya se ejecutaron con verify y conservan el fallo de RAG y las once omisiones preexistentes.
Failsafe no lleva selector ni skip. Los resultados separados no sustituyen un verify aprobado.
La cobertura se calcula con los unitarios actuales y los IT del reactor. El archivo de la
ejecución diagnóstica mezclada se preserva por separado y no mide el código actual.


## Cierre de validación — 15/10/2026

Código validado: f087be42f812f41b0863faa9dd0aa053828df68f. La consolidación partió de
0a8bed34 y preservó los pendientes anteriores. El commit documental posterior no altera código.
Los resultados pertenecen al baseline aislado de esta rama, **sin el merge de #182**.

| Control | Resultado comprobado |
|---|---|
| git diff --check, incluido diff acumulado desde 310ff4be | Sin errores |
| mvnw compile | Correcto; la ejecución posterior del reactor también compiló f087be42 |
| Núcleo focal ampliado | 69 casos, cero fallos/errores/omisiones; incluye 31 PostgreSQL |
| GatewayEconomicExecutorTest después del ajuste PMD | 16 casos, cero fallos/errores/omisiones |
| Checkstyle / PMD con reglas versionadas, todos los módulos | Aprobados; cero violaciones, sin modificar reglas ni supresiones |
| verify completo, dos intentos sobre 195a2b6b | Fallido: 4.384 unitarios en el reactor, un fallo, cero errores, doce omisiones preexistentes |
| Desglose del verify | app: 4.346 / un fallo / once omisiones; fake: 25 aprobados; ONNX: 13 / una omisión |
| IT completos con clases actuales del reactor | 846 casos, cero fallos, cero errores, dos omisiones, cero flakes; BUILD SUCCESS |
| EconomicLedgerIT dentro de ese conjunto | 31 aprobados, sin omisiones, PostgreSQL 16 + Flyway completo |
| jacoco:report | Correcto; 1.472 clases del módulo app |
| jacoco:check@check en app | Aprobado: todos los controles vigentes se cumplen |
| verify completo sobre el esquema combinado con #182 | No ejecutado: no se autoriza merge automático y hay colisión de versiones |

El único fallo del verify completo fue RagAlertsPromtoolTest: salida 127 por la ruta enviada
al Bash Windows/WSL. No se excluyó ni reparó su test o el módulo RAG. Por eso el pipeline
completo **no está aprobado** ni se declara esta rama lista para PR. El ajuste posterior de
f087be42 únicamente reordena el campo de telemetría para cumplir PMD; se volvió a compilar,
probar el ejecutor y ejecutar controles estáticos y todos los IT sobre ese código.

Las dos omisiones IT pertenecen a RagQualityCalibrationIT (condiciones opt-in ya existentes).
Las doce unitarias son once de app y una del módulo ONNX; no se agregaron omisiones.
Se conservan los reportes previos por la restricción de no limpiar: las cifras se toman de
los agregados de cada ejecución y de failsafe-summary.xml, no de sumar archivos antiguos
presentes en target.

### Cobertura actual, no heredada de #7903

| Medida en app | Cubierto / total | Porcentaje |
|---|---|---|
| Instrucciones, gate vigente | 114.495 / 118.492 | 96,63 % |
| Líneas | 22.752 / 23.607 | 96,38 % |
| Ramas | 6.989 / 8.074 | 86,56 % |

Por instrucciones: domain/ai/economy 100 % (767/767);
application/service/gateway/economy 99,09 % (545/550);
adapter/out/persistence/economy 95,85 % (2.520/2.629).
Los paquetes normados domain y domain/rag tienen 98,48 % y 98,19 % respectivamente.
El umbral vigente sigue en 90 % de instrucciones según el POM; la cobertura de ramas se
informa sin atribuirle otro umbral ni modificar el gate.

El archivo JaCoCo anterior se preservó antes del verify; la ejecución con SPI antiguo también
se archivó y se restauró el archivo de unitarios actuales antes de medir los IT válidos.
El reporte vigente combina esos unitarios con la nueva ejecución del ejecutor y los IT del
reactor. No se suman resultados de #7903 ni del runtime descartado. El 78,18 % de #7903
corresponde a sus reportes históricos con IT que no inicializaron Docker, no a esta rama.

### Diagnóstico de cierre del fork

Failsafe terminó con cero fallos/errores y exit 0, pero registró cierre forzado del fork
después de 30 segundos de espera tras System.exit(0). El dump conserva a main esperando
ApplicationShutdownHooks y a SpringApplicationShutdownHook esperando un latch en
DefaultLifecycleProcessor. No se determinó la causa raíz de ese cierre global ni se
alteraron timeouts, pools, infraestructura o tests ajenos para ocultarlo.
Se conserva como incidencia de lifecycle de la suite, separada de las aserciones económicas.

### Trazabilidad y preservación

| Commit local | Bloque |
|---|---|
| daea4735 | Pendientes físicos/precio conciliados, V139 propia y fallos JDBC/commit tipados |
| 05526251 | Fixture PostgreSQL aislado, nueve escenarios adicionales y límites de apertura compatibles con SQL |
| 195a2b6b | Métricas de rechazos por comando/motivo y cuatro regresiones |
| f087be42 | Orden de declaraciones exigido por PMD, sin cambio funcional |

Los archivos y resultados iniciales, los gates fallidos y los reportes válidos se conservan
en el directorio Git administrativo de este worktree. No se versionan informes privados,
laboratorios, logs ni datos de producción. La rama ce6019a4 de #7903 sigue limpia e intacta.
El runbook y el documento de diseño registran la colisión final V138/V139 con #182 y los
acuerdos necesarios antes de integrar, asignar versiones propias o activar el mecanismo.
