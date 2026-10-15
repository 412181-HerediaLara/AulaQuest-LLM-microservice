# Economía durable — matriz y evidencia del incremento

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
