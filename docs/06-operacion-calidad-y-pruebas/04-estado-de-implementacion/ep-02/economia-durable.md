# Sprint 3 — infraestructura económica interna del Gateway

La [arquitectura canónica del Gateway](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
explica componentes, once diagramas e integraciones. Este archivo conserva invariantes de
implementación y antecedentes; no redefine contratos ni aprueba políticas de producto.

## Estado vigente — integración de develop y frontera física

Baseline integrado: `origin/develop` en `74c719b583a7b36ed1662ebb327e231cbda133b1`,
que contiene #182, #184 y #186. Se aplicó el rebase indicado por el workflow; se conservaron los quince
commits propios mediante referencias locales de preservación y range-diff. La actualización
posterior desde 2f4cf94a reaplicó los 21 commits propios sin conflictos. Los cuatro cambios
Angular 21 → 22 de AGENTS.md entraron con autorización puntual del usuario. CLAUDE.md no se editó.

Las migraciones propias definitivas de este bloque son **V142**, **V143** y **V144**.
Las V138/V139 de Picco y V140 de Moderación se preservan sin cambios. V141 está propuesta
por #187 y se reserva para ese equipo. V97 de #7903 no se importa.
Las secciones de evidencia previas conservadas más abajo describen cortes históricos: las colisiones y la ausencia
de conexión física allí mencionadas quedaron superadas por este bloque, sin validar retroactivamente
esos resultados contra otro código.

### Recorrido conectado y responsabilidad de cada frontera

1. `ModelInvocationService` abre una correlación técnica por operación, sin decidir pagador.
   La identidad se comparte entre candidatos y retries explícitos; EVALUATOR conserva su único
   deployment y TUTOR conserva su selector, deadline, prioridades y elegibilidad.
2. `GatewayExecutor` mantiene la admisión presupuestaria y el breaker existentes. Con observación
   habilitada abre una sesión por intento, antes de crear el worker.
3. `AiCallScope.propagate` lleva atribución, curso, correlación física y MDC al worker de
   `callOnce` y `TutorTimedCall`, restaurando el contexto anterior incluso ante errores.
   El contexto físico complementa AiCallScope; no lo reemplaza.
4. `ProviderInvocationGateway` conserva ProviderSecretStorePort, resolución de Vault, validación
   de credenciales, transportes HTTP y observaciones de fingerprint integrados. Solo después de
   resolver y validar la credencial, `PhysicalProviderCall` prepara el intento en PostgreSQL.
5. El intento registra proveedor/modelo/deployment y la credencial realmente utilizada.
   `credential_scope` deriva de su propietario resuelto GLOBAL/COURSE; no de un header del
   cliente ni de la cuenta lógica. Se reutilizan las columnas y el enum de V138.
6. La preparación confirma la fila AUTHORIZED antes de entrar al adapter. Un replay, un fallo
   de lectura/escritura o la pérdida del acknowledgement no permiten despacho. Después de una
   resolución de secretos tardía se vuelve a comprobar el cierre y el plazo, evitando iniciar
   un intento cuando el llamador ya agotó su espera.
7. El worker guarda el uso antes de la normalización funcional. El Gateway cierra VALID o
   INVALID después de validar; un timeout conserva incertidumbre. Una respuesta tardía refina
   uso y costo de la misma identidad, conserva TIMEOUT y no confirma saldo.
8. Con observación habilitada, GatewayUsageLog conserva buffer y métricas y desactiva su
   escritura por AiCallLogWriter. Rechazos de breaker, presupuesto o resolución de secretos
   no generan falsas filas físicas. No se usa su cola descartable para hechos económicos.

`GatewayPhysicalAccounting` es el adaptador de ejecución del recorrido real; reutiliza
PhysicalAttemptPort y la misma bitácora que GatewayEconomicExecutor. No introduce otro ledger
ni liquida cuentas de alumno/curso. `EconomicFailure` es un guardarraíl: corta retries y
failover para impedir eludir una falla contable.

### Cierre del permiso ante rechazo económico temprano

Los rechazos económicos anteriores al worker se convierten en NonTransient para reutilizar
el cierre legacy: devuelven permiso HALF_OPEN, producen un único diagnóstico y no reintentan
ni acceden al proveedor. La regresión GatewayEconomicAdmissionFailureTest usa el breaker real:
reprodujo permiso retenido antes de corregir y pasó después. LegacyTimedCall contiene el
worker extraído del ejecutor, conservando su algoritmo, timeout, clasificación e interrupción.
La extracción responde al gate de complejidad y no cambia las políticas de TUTOR/EVALUATOR.

GatewayEconomicExecutor conserva su puerto interno protegido, sin caller funcional nuevo.
Una futura integración lógica debe reutilizar identidad y autorización de la misma fila:
no envolver una llamada ya observada con otro escritor o wrapper independiente.

### Uso, precio, incertidumbre e identidad

- Chat y streaming distinguen cero reportado, uso parcial y ausencia. Si ambos conteos faltan,
  la estimación local chars/4 queda etiquetada ESTIMATED; un reporte parcial conserva sus nulls.
- Embeddings conserva el contrato legado: inputTokens=0 es ambiguo y se trata como estimación;
  el lote se registra una sola vez, con su deployment, sin multiplicar tokens por vector.
- El precio se toma exclusivamente de AiModelPricePort.findSnapshot al preparar: tasas, vigencia
  e identidad del catálogo. No se usa el precio de configuración legacy como precio físico
  comprobado. Precio ausente o uso insuficiente conserva cost_usd=NULL y calidad UNKNOWN.
- Una respuesta HTTP de error comprobada se registra FAILED. Un fallo de transporte no prueba
  ausencia de consumo: queda UNKNOWN. Los timeouts no equivalen a costo cero.
- V144 protege la pareja credential_id/credential_scope y su inmutabilidad en intentos económicos.
  No modifica la resolución de credenciales ni las constraints administrativas de Picco.
- AiCallLogRepository y AiConsumptionRepository reconocen VALID como éxito, conservando
  compatibilidad con OK histórico sin cambiar sus DTOs o contratos públicos.
- No hay garantía de exactamente un envío físico: la autorización precede al adapter, y un SDK
  puede efectuar varias requests internas. Los chats integrados usan el transporte HTTP vigente;
  los retries internos de otros adapters requieren distinguirse del retry explícito del Gateway.
- Los requests físicos necesitan X-Request-Id y traceparent presentes en MDC. Su ausencia rechaza
  el intento observado; no se inventa correlación ni se permite gasto protegido sin configuración.
- La cota transaccional de dos segundos no garantiza un deadline extremo a extremo de conexión
  y commit. Un fallo de persistencia posterior al proveedor puede dejar AUTHORIZED sin evidencia:
  se recupera como UNKNOWN, sin reenvío automático.

### Compatibilidad comprobable y pendientes de F7

El handover utilizado es la síntesis aportada por el usuario, contrastada con ADR-027,
arquitectura 14, el plan de API keys y el registro del 14/10 integrados. No se afirma haber
leído un documento externo de 652 líneas.

La atribución física y la durabilidad pertenecen al Gateway. Picco mantiene Vault, ABM,
selección administrativa, configuración por curso y frontend. Este bloque no descuenta
ai_provider_funds ni course_ai_budget, ni decide la distribución entre bolsa y asignaciones.
El acuerdo F7 debe precisar esos débitos y la presentación de calidad/desglose en reportes.
COURSE cambia la facturación comercial, no elimina el control presupuestario interno.

La cobertura conectada exige pasar por GatewayExecutor. El adapter de Calibración invoca
ProviderInvocationGateway por su contrato específico y permanece fuera de esta conexión:
necesita coordinación con su dueño para aportar sesión/identidad/admisión sin duplicar su consumo.
El streaming administrativo crea además un worker antes del Gateway; la propagación de su
contexto externo pertenece a esa integración con Picco y no se modifica unilateralmente.
Estos límites impiden considerar autorizada una activación general de observación.
Las estimaciones/sumas legacy tampoco son un contrato de costo total si existen UNKNOWN.

Siguen bloqueados F5/G177, el piso de asignaciones conectado al administrador, los pagadores,
las tarifas, la apertura por cohorte, la política monetaria de incertidumbre y la activación.
Ambos flags conservan default false; no hay OpenAPI definitivo nuevo, rutas de reconciliación,
scheduler económico, F8, cambios de servidor o migraciones productivas.

### Evidencia final del baseline integrado

La validación del baseline 74c719b5 aprobó 50 IT económicos PostgreSQL y registra 93,48 %
de cobertura de instrucciones. Checkstyle y PMD pasaron en los diez módulos. El verify sigue
**fallido** por RagAlertsPromtoolTest en Windows. El intento completo de IT tuvo dos referencias
de versión incorrectas; se corrigieron y se repitieron los 50 económicos. El consolidado de XML
contiene 1.037 aprobados y dos omitidos, sin equivaler a una repetición completa de la suite.
La [matriz vigente](economia-durable-pruebas.md) separa estos resultados de los cortes anteriores.

La activación del evaluador por curso de #186 proviene del baseline de sus responsables;
este incremento no cambia su funcionalidad.

## Cierre acotado para revisión Draft

| Categoría | Estado del incremento |
|---|---|
| Implementado y conectado opt-in | Registro físico por intento, uso/calidad, credencial y cierre técnico |
| Implementado y probado sin caller funcional | Ledger lógico, fencing, apertura y reconciliación internas |
| Desactivado deliberadamente | Ambos flags económicos, tarifas y cobros reales |
| Pendiente externo | G177/F5, F7, pagadores, piso de asignaciones e integraciones funcionales |
| Cierre de calidad | El resultado final y cualquier gate fallido se registran en la matriz |

Estos pendientes no amplían esta PR ni condicionan su revisión Draft desactivada. No se
conectan funcionalidades adicionales para intentar cerrar otras historias. Los antecedentes
que siguen son cortes históricos: referencias antiguas a colisiones, Docker o callers no
sustituyen el estado vigente de arriba.

## Antecedentes — alcance y control de ejecución

Incremento en desarrollo, sin activación de cobros ni rutas HTTP nuevas. No constituye una
aprobación de K1, ADR-027, tarifas o pagadores. Las cuentas de curso y alumno son identidades
técnicas; su selección funcional requiere una decisión posterior.

Base de creación comprobada el 15/10/2026: `origin/develop` en
`310ff4be2d30cd070737dbab09a4f32f529a8d05`. Rama aislada:
`feature/s03/llm-s03-ai-gateway-economia-durable`. El checkout
`integration/pr-156-rag`, el laboratorio y los worktrees anteriores se preservan.
Al cierre, origin/develop avanzó a 2f4cf94ad42f968effae4a1aecc5f56e985fd10f con #182: las
versiones V138/V139 locales ahora colisionan y quedan bloqueadas para integrar.

Antecedente F0: la recuperación de #7903 fue selectiva; se preservaron sus nueve commits originales
(`b6aaaf8fbee5d0086061296277b76fbefc2aee63`). Los dos archivos locales se preservaron adicionalmente
en el directorio común de Git, fuera del árbol versionable. La consolidación posterior se registra
al final de este documento: #7903 avanzó a trece commits y quedó limpia. No se importan su V97, los cambios
de Tutor ni OpenAPI. Se reutilizan conceptos de reserva y bloqueo por curso, corrigiendo el
fencing, los estados inciertos y la autorización de cada intento.

## Fases autorizadas

1. F0: aislamiento, baseline, preservación y comprobación de dependencias.
2. F1: identidades, evidencia de uso/costo, estados y puertos internos.
3. F2: persistencia del intento físico antes del despacho, con una única bitácora canónica.
4. F3: ledger lógico, reserva atómica, fencing y cierre idempotente.
5. F4: recuperación, reconciliación interna, métricas y pruebas de fallos.
6. Validación y documentación del incremento; integración funcional separada.

Cada fase registra aquí su evidencia. La guía de ejecución es este documento; los informes
privados no se publican ni se convierten en documentación normativa.

## Dependencias bloqueadas

- **G177 / F5**: #177 introduce un presupuesto agregado por función y día UTC, no solamente
  por corrida. No se implementa otra autoridad persistente para ese recurso. Su HEAD observado
  fue `6f7fbeafded2923844ee82c008b367cba1eaef1e`; #177 ya está integrada en el develop
  observado durante la consolidación. Eso no resuelve G177 ni autoriza copiar su implementación.
- **#182**: integrada durante la validación, el 15/10/2026 a las 08:35:02 UTC, merge 2f4cf94a
  y HEAD d68a8d1c. No se copia Vault ni la selección administrativa ni se mezcla el baseline.
  Sus V138/V139 ocupan las versiones de los borradores locales. Las identidades económicas
  deben sobrevivir al cambio de candidato,
  deployment y credencial; una credencial nunca define por sí sola el pagador.
- **Producto**: tarifas, pagadores, resolución monetaria de incertidumbre y apertura histórica
  requieren aprobación. Ninguna configuración ausente habilita despacho protegido.
- **Integración funcional**: Tutor, material lookup, asignaciones y CourseBudgetService requieren
  autorización específica. El núcleo se demuestra mediante fixtures propios del Gateway.

## Evidencia F0

- Worktree nuevo y limpio desde develop remoto actualizado, sin cambiar ramas anteriores.
- Migraciones de develop hasta V98; #174, #177 y #182 se revisaron para evitar sus versiones.
- Docker Desktop no responde por `dockerDesktopLinuxEngine`. No se inicia ni modifica
  infraestructura. Las pruebas PostgreSQL se escribirán sin declarar garantías empíricas hasta
  ejecutarlas con un motor real.
- Sin proveedores comerciales, push, PR, escrituras de Taiga ni acceso a producción.

## Evidencia F1

- Modelos puros de cuenta, intención, tarifa explícita, claim, estado, uso y precio.
- Puerto de ledger separado de observación física; ambos conservan identidades estables.
- Uso parcial conservado: se guarda el conteo conocido, sin calcular un costo completo.
- Cinco tests de invariantes ejecutados sin fallos; compilación correcta.
- Checkstyle y PMD del módulo app correctos tras ajustar código y documentación.
- No hay selección de pagador, tarifa productiva ni contrato público nuevo.

## Arquitectura implementada en el incremento

### Separación de autoridades

| Concepto | Fuente | Alcance del incremento |
|---|---|---|
| Costo físico | Una fila de ai_call_log por identidad de intento | Uso, precio aplicado, resultado y calidad; ningún cargo lógico implícito |
| Saldo lógico | gateway_economic_operations y apertura histórica inmutable | Reserva/cierre sobre asignaciones vigentes; tarifa y cuenta explícitas |
| Presupuesto operativo | GatewayBudget vigente; acuerdo G177 pendiente | No se crean tablas ni puertos competidores de GatewayBudgetPort de #177 |
| Asignaciones | course_ai_budget y student_ai_allocation existentes | Solo lectura bajo el lock de cohorte; su administración no cambia |
| Créditos de plataforma | Sin decisión aprobada | No se implementan |

El puerto PhysicalAttemptPort admite observación sin cuenta ni tarifa. El ledger puede añadir
su referencia a la misma fila física. No se crea otra tabla de consumo ni se suman eventos de
auditoría para calcular gasto.

### Estados y fronteras

- HELD: fondos retenidos sin permiso de red. El lease vencido puede renovarse con otro token
  y generación, o recuperarse como RELEASED. El dueño anterior queda invalidado.
- EXPOSED: la autorización y la fila física ya fueron confirmadas en PostgreSQL. La red puede
  haberse ejecutado aunque el proceso no haya recibido el resultado del commit.
- CONFIRMED: un único cargo lógico. El cierre exige evidencia técnica VALID de un intento de
  la misma operación y un claim vigente. El replay exacto no repite cargos ni eventos.
- RELEASED: terminal. Una clave ya cerrada no autoriza otro despacho automáticamente.

~~~mermaid
stateDiagram-v2
  [*] --> HELD: reserva atómica
  HELD --> HELD: lease vencido, nuevo token y generación
  HELD --> EXPOSED: autorización + intento durable
  HELD --> RELEASED: sin despacho o recuperación
  EXPOSED --> CONFIRMED: resultado válido y claim vigente
  EXPOSED --> CONFIRMED: conciliación explícita con evidencia
  EXPOSED --> RELEASED: conciliación explícita con evidencia
  CONFIRMED --> [*]
  RELEASED --> [*]
~~~

Cada intento tiene identidad propia y secuencia única dentro de la operación. Un candidato puede
fallar y permitir el siguiente; todos comparten la reserva lógica. La confirmación no suma los
costos físicos a la tarifa lógica.

No se mantiene una transacción abierta durante la red. Los comandos rechazan transacciones
ambientales para impedir que una autorización aparentemente exitosa siga sin commit o quede
bloqueada por un lock de cohorte retenido por el mismo llamador.

### Incertidumbre y recuperación

Una fila AUTHORIZED prueba permiso durable, no prueba recepción por el proveedor. Un crash entre
commit y envío deja una exposición conservadora. Recuperar un lease no prueba que el envío no
ocurrió. EXPOSED conserva fondos; el intento pendiente pasa a UNKNOWN y no se reenvía por ese
hecho. Solo HELD, nunca expuesto, puede liberarse automáticamente por vencimiento.

La evidencia tardía puede actualizar el intento físico sin confirmar un cargo con claim vencido.
Un timeout posterior no borra uso conocido. La reconciliación es un comando interno con generación
esperada y referencia auditable; no tiene endpoint ni ejecución programada. Una referencia de
operador debe representar evidencia suficiente: el software no fabrica confirmación del proveedor.

No se promete exactamente un envío físico. Hay ventanas entre autorización, SDK y proveedor; un
proveedor puede procesar después de una cancelación. Los callbacks protegidos deben deshabilitar
retries internos del SDK y reutilizar el deadline existente. Los retries o candidatos adicionales
requieren otro intento explícito, sin otra tarifa lógica.

### Migración y compatibilidad

Las V138/V139 económicas locales son borradores de esta rama y ahora colisionan con las
V138/V139 integradas de #182. No se aplican a un entorno compartido ni se integran hasta acordar
el orden y las nuevas versiones propias. No se modifica V97 de #7903 ni ninguna migración
integrada de #177/#182. La V138 económica local conserva las filas anteriores como
LEGACY, agrega metadatos y permite NULL para uso/costo desconocido. Amplía la capacidad de costo
físico sin introducir importes predeterminados.

Los agregados históricos que usan SUM siguen devolviendo sumas conocidas; no prueban costo total
si existen filas UNKNOWN. No deben usarse como autoridad estricta sin adaptar su contrato de
calidad en una integración aprobada. No se modifica aquí su superficie HTTP.

Los informes de saldo público siguen siendo informativos. Antes de habilitar cobros falta acordar
el piso de asignaciones con CourseBudgetService y la apertura histórica por cohorte. El lock
compartido hace atómicas las reservas propias; por sí solo no impide que un administrador ajeno
reduzca una asignación ignorando retenciones. Esa integración continúa bloqueada.

### Flags y frontera funcional

Los defaults internos son:

- llm.gateway.economy.observation-enabled=false
- llm.gateway.economy.charging-enabled=false

La observación no requiere activar cobro. El camino protegido exige ambos flags, cuenta abierta,
tarifa explícita y capacidad vigente. El llamador debe aportar la admisión operativa existente y
el deadline; no hay bypass por configuración ausente. No existen callers funcionales nuevos ni
rutas HTTP que activen este mecanismo. Los fixtures usan importes sintéticos.

Al conectar el mecanismo con GatewayExecutor se debe sustituir la escritura legacy de ese
mismo intento, conservando métricas sin insertar una segunda fila. Esa conexión se valida como
subfase explícita; no se conecta por cuenta propia a Tutor, Calibración u otros módulos.

### Observabilidad

Las métricas llm.gateway.economy.* registran autorización nueva/replay, persistencia correcta o
fallida, calidad de uso/costo, observaciones físicas y rechazos normalizados por comando. Las etiquetas son enums acotados: no llevan
curso, alumno, request id, claves, prompts ni respuestas. Los contadores son diagnóstico de
actividad; ai_call_log es la fuente de hechos durables. No usar métricas para liquidar saldo.

## Evidencia F2/F3 — persistencia y ledger

Archivos: V138, adapters bajo adapter/out/persistence/economy, puertos económicos y
AiModelPriceRepository. El snapshot del precio conserva id de catálogo y vigencia; no modifica
la administración de modelos. Los SQL anteriores y el puerto presupuestario de #177 no cambian.

La persistencia usa TransactionTemplate, bloqueo por cohorte compatible con V91, unicidad de
clave de operación e identidad/secuencia física, y fencing por token más generación. El corte
histórico y los eventos son append-only. Triggers impiden reescribir identidades, importes o
precios; una FK compuesta exige que el intento ganador pertenezca a su operación.

Se revalida la asignación vigente antes de autorizar un despacho y de renovar un claim HELD,
sin reservar dos veces. El recuperador no vuelve a seleccionar indefinidamente exposiciones ya
marcadas UNKNOWN: evita que estas impidan recuperar otras reservas nunca despachadas.

La reserva y el intento se confirman antes de devolver permiso a la red. La escritura es síncrona;
no entra a la cola descartable de AiCallLogWriter. Una falla de persistencia se propaga y no
autoriza ejecución. No existe almacenamiento alternativo de emergencia con datos sensibles.

Pruebas PostgreSQL/Flyway: 31 escenarios ejecutados en EconomicLedgerIT durante la consolidación.
Incluyen dos conexiones/instancias, rollback después de insertar el intento, última unidad,
fencing, A→B→C, costo desconocido, corte, recuperación e inmutabilidad SQL. El contenedor propio
aísla sus hechos append-only de la limpieza global de fixtures legacy; no se debilita ningún
trigger ni se eliminan tests. No se declara garantía de concurrencia a partir de mocks.

## Evidencia F4 — ejecución interna y captura de uso

Archivos: GatewayEconomicExecutor, EconomicInvocation, EconomicTelemetry, ProviderReply,
los adapters OpenAI-compatible/Anthropic/Gemini y LangChain4jModelAdapter.

- El ejecutor exige flags explícitos y conserva el deadline y la admisión operativa existentes.
- Un callback fallido conserva exposición; no libera dinero automáticamente.
- Una respuesta técnicamente inválida conserva tokens y costo físico cuando están disponibles.
- Una respuesta tardía se registra físicamente, pero no confirma el cargo lógico.
- Un error al persistir uso impide confirmar; no dispara un retry automático del SDK.
- Los adapters recuperan usage del objeto ChatResponse. El runtime conserva valores parciales
  o nulos. La vista SPI legacy mantiene constructores y getters; no cambia HTTP/OpenAPI.
- La solicitud con retries deshabilitados respeta esa opción incluso sin deadline contextual.
- El texto de ProviderReply se redacta en toString; la bitácora no almacena contenido.

El núcleo no se conecta todavía a funcionalidades externas ni sustituye silenciosamente la
bitácora legacy de GatewayExecutor. Esa conexión necesita primero verificar PostgreSQL/Flyway y
suprimir la segunda escritura del mismo intento, con regresión de routing y captura tardía en
la frontera SDK. No requiere decidir tarifas para una observación física aislada; no habilita
por sí sola cobros o una nueva autoridad presupuestaria.

La matriz ejecutable y las limitaciones están en [evidencia de pruebas](economia-durable-pruebas.md).

## Recuperación selectiva de #7903

| Antecedente | Recuperación en este incremento |
|---|---|
| 2af50f6c, 9373bfcb | Separación de guard y flags apagados; no se fija K1 ni se copian tarifas |
| a93d56c9, 7cfb33de, b6aaaf8f | Contratos HTTP, release de idempotencia y conexión Tutor quedan pendientes; no se importan |
| 19912ade | Se conserva la intención de probar PostgreSQL real; los fixtures nuevos no limpian tablas globales |
| f04c0aee | Documentación nueva conforme a EP-02; sin publicar los informes privados |
| 9def80ae | Reserva y lock de cohorte, con estados, unicidad y transacciones corregidos en V138 |
| ba19f7ee | Una operación con varios candidatos; autorización física por intento y un único cierre lógico |

Antecedente de F0, superado por los cuatro commits recientes de #7903: el parche local de
AiBalanceReservationRepository aceptaba un replay mirando solo el estado
destino cuando el UPDATE no afectaba filas. No se traslada esa regla: todo replay lógico verifica
token y generación antes de aceptar el cierre. El test local sin seguimiento tenía un seed con
seis columnas y siete valores, además de limpieza global con TRUNCATE. Ese estado histórico fue preservado antes de consolidar; no se atribuye al HEAD actual ce6019a4.
EconomicLedgerIT usa seeds válidos por cohorte y conexiones independientes.

No se realizaron cherry-picks completos ni se trasladaron cambios funcionales de Tutor,
CourseBudgetService, OpenAPI o administración. Los nueve commits originales siguen alcanzables
en su rama. Las dos copias adicionales de preservación coinciden por SHA-256 al cierre de F4.

## Refinamiento y conciliación física

El uso conocido no se degrada por una observación posterior incompleta. Los conteos reportados
pueden completar un reporte parcial o reemplazar una estimación. Dos conteos reportados que se
contradicen se rechazan para evitar elegir uno silenciosamente. Esta regla vive en dominio y
se prueba sin mocks en PhysicalEvidenceRefinementTest; no modifica el cargo lógico.

PhysicalAttemptPort.reconcilePrice permite resolver exclusivamente un precio inicialmente
UNKNOWN, con snapshot histórico y referencia explícita. V139 conserva esa referencia, exige
vigencia anterior al intento y mantiene inmutable cualquier precio ya conocido. Se recalcula
la misma fila canónica; no se agrega otro consumo ni se confirma otra tarifa. Si faltan tokens,
el costo continúa desconocido. No se elige una tarifa oficial ni se consulta una credencial.

V139 no modifica el archivo V138: extiende su esquema y su guard propio. Ambas versiones están
libres en el corte inicial de PRs (#174, #177, #178, #179, #181 y #182), pero ese dato fue
superado por el merge de #182 al cierre. **Antes de integrar o
aplicar en un entorno persistente, acordar el orden con sus responsables**: otros PRs pendientes
incluyen versiones menores. No habilitar out-of-order ni alterar Flyway para resolverlo por
cuenta propia. Los tests locales deben usar una base descartable. Una integración conjunta
antes del despliegue es una alternativa a coordinar. #177 está integrada en el develop observado
durante la consolidación; la rama aislada todavía conserva su baseline original.


Las transacciones económicas tienen una cota JDBC de dos segundos; un IT específico verifica
contención de lock sin crear reserva. No se modifica el pool ni la infraestructura compartida.
La cota no demuestra un plazo extremo a extremo de adquisición de conexión o commit: al conectar
el núcleo con el Gateway hay que conservar su deadline global y probar cancelación real.

La ejecución focalizada previa de 110 casos se conserva como antecedente. Los resultados vigentes
de esta consolidación y los gates completos figuran en la matriz de evidencia enlazada.

## Consolidación con #7903 — 15/10/2026

### Estado inicial y evidencia preservada

- Sprint 3: HEAD 0a8bed3464857d25fe045a8adbfb9ead12a7d61e, nueve commits propios,
  diez archivos modificados y dos sin seguimiento. Base común con develop: 310ff4be.
- #7903: HEAD ce6019a4d7ba33b4b1f87dce8ac7fe20090a296e, trece commits propios,
  árbol limpio. Base común: 35333b7a. Esa rama se consulta, no se modifica.
- develop comprobado en 243c8c4e: 168 commits exclusivos frente a Sprint 3 y 314
  frente a #7903. No se hace merge, rebase ni cherry-pick.
- Sin procesos Java/Maven activos al inicio. El único chat Codex activo es el
  de esta ejecución; los procesos app-server/exec-server globales no son builds.
- Archivos pendientes, patch y reportes previos preservados en el directorio Git
  administrativo de este worktree, subdirectorio consolidacion-7903-2026-10-15T07-37-59-206Z.
  No se utiliza git clean, reset ni limpieza Maven: se conserva evidencia previa.
- Docker respondió 29.7.2. Esto habilita intentar los IT; no demuestra su aprobación.

### Matriz de decisión — corte inicial 243c8c4e

La revalidación final de #182 al cierre figura más abajo y supera su estado inicial.

| Funcionalidad | #7903 | Sprint 3 | Diferencia / riesgo | Versión y acción | Tests a conservar |
|---|---|---|---|---|---|
| Guard | AiBalanceGuard conectado, K1 provisional | GatewayEconomicExecutor interno y flags separados | Copiar el guard fijaría política y conexión funcional no autorizadas | Conservar frontera neutral S3; no transportar K1 ni el guard antiguo | Defaults sin interacciones y ausencia de callbacks |
| Reserva lógica | Solo alumno, tarifa y reserva V97 | Cuenta alumno/curso explícita, tarifa versionada, V138 | Dos autoridades si se importan las tablas antiguas | Un solo EconomicLedgerPort, sin V97 | Última unidad y duplicado entre instancias |
| Estados | HELD/UNCERTAIN/CONFIRMED/RELEASED | HELD/EXPOSED/CONFIRMED/RELEASED | UNCERTAIN y EXPOSED representan exposición incierta, con diseños distintos | Mapear conceptos; conservar EXPOSED y CHECK de V138 | Transiciones reales PostgreSQL |
| Claims y fencing | Token retenido tras corrección | Token, generación y lease; replay sin capacidad | S3 es más estricto: confirmación tardía necesita conciliación | Conservar S3; adaptar regresiones de dueño anterior y terminales | Claim vencido, reemplazado y repetido |
| Locks | Retorno PostgreSQL void corregido | RowCallbackHandler correcto desde EconomicSql | Corrección equivalente | No duplicar ni cambiar lock | Última unidad, contención y SQL real |
| Identidad | Cuenta/servicio/operación/key + fingerprint | Caller/operación/key global + cuenta/tarifa inmutables | S3 rechaza también cambio de cuenta; replay no autoriza red | Conservar S3; agregar fingerprint aislado y colisión entre cuentas | Unicidad, fingerprint y command conflict |
| Exposición | Transición antes de proveedor, sin fila de intento durable | Autorización y fila ai_call_log en la misma transacción | El replay de exposición antiguo no equivale a nuevo permiso físico | Conservar authorize por intento; nunca reusar false como permiso | Rollback tras INSERT, doble autorización |
| Failover | Una reserva compartida A→B | Una reserva y hechos físicos separados A→B→C | La identidad física debe variar por envío; la lógica no | Conservar S3 | Failover, reintento explícito y ganador único |
| Recuperación | Reclamo de HELD; UNCERTAIN retenido | HELD liberable o renovable, EXPOSED retenido; intentos UNKNOWN | No copiar reglas de TTL que liberen incertidumbre | Conservar S3 y adaptar carreras de recuperación/confirmación | HELD vs EXPOSED y no starvation |
| Uso físico/cargo lógico | ai_call_log y ledger separados, sin integración física completa | ai_call_log canónico con tokens, precio y calidad | Duplicación si se conectan ambos escritores por intento | Conservar registro único S3; no transportar writer anterior | Uso parcial, tardío, costo UNKNOWN y conciliación |
| Persistencia fallida | DataAccessException/TransactionException normalizadas | Solo DuplicateKeyException normalizada | Fallos de apertura/commit escapan sin categoría económica estable | Recuperar intención en error interno S3, con causa y sin nuevo HTTP | Consulta, apertura, commit y rollback |
| Errores HTTP | 429/503 y release HTTP idem en Tutor | Núcleo interno, sin rutas nuevas | Copiar HTTP/Tutor altera una integración fuera de autorización | No transportar archivos; conservar contrato propuesto para coordinación | Los tests de #7903 siguen en su rama; no validan S3 |
| Asignación V91 | LogicalBalanceFloorPort conectado a CourseBudgetService | Revalida capacidad antes de despacho; no intercepta reasignación | Lock compartido solo no impide reducir fondos ya retenidos | Bloqueo de integración con dueño de asignaciones; no modificar servicio | Fixtures de capacidad actual; concurrencia V91 no acreditada |
| Apertura histórica | Congela SUM al primer uso por alumno | Corte explícito e inmutable por cuenta/cohorte, con referencia | Política del corte y doble cómputo requieren acuerdo | Conservar apertura explícita S3; no inferir saldo/costo cero | Apertura repetida, conflicto y aislamiento |
| Migraciones | V97 propia en conflicto con RAG | V138 y V139, sin autoridad presupuestaria paralela | #182 sigue proponiendo V99/V100 ya ocupadas | No importar V97; preservar V138/V139 y revalidar versiones antes de integrar | Flyway completo en contenedor descartable |
| Presupuesto F5 | Presupuesto Gateway anterior | Sin segunda autoridad persistente | #177 ya integrada a develop, pero G177 sigue pendiente de contrato | Mantener bloqueado F5; no copiar sus tablas/puertos | Ninguna garantía distribuida nueva |
| Administración | Fuera del incremento | Sin Vault ni selección administrativa | #182 abierta; credencial no implica pagador | Compatibilidad pendiente de acuerdo con Picco | Fixtures sin claves reales |

### Secuencia de esta consolidación

1. Ejecutar el núcleo existente con los pendientes preservados, en PostgreSQL si el cliente conecta.
2. Corregir defectos demostrados y completar la conciliación de precio pendiente sin otro ledger.
3. Adaptar normalización y regresiones útiles de #7903; no copiar sus archivos completos.
4. Ampliar únicamente bloques técnicos independientes del Gateway con pruebas.
5. Ejecutar compile, gates, reporte y check JaCoCo sobre esta rama; no atribuirle resultados de #7903.

El 78,18 % de #7903 provino de una ejecución con 4.226 unitarios y 768 errores de
inicialización en IT por Docker inaccesible. Su reporte tenía 88.712/113.470
instrucciones y el adapter del ledger 108/650. No es cobertura de Sprint 3 ni
demuestra que el SQL estuviera probado. Los reportes previos de S3 registraban
838 IT, 803 errores y 14 omisiones; se preservan y reemplazan como evidencia
vigente únicamente después de nuevas ejecuciones sobre el árbol consolidado.


### Resultado técnico consolidado

- Se incorporó PERSISTENCE_UNAVAILABLE para fallos de apertura, consulta y commit, conservando
  la causa interna. No define un status HTTP ni oculta la posibilidad de commit confirmado
  cuya respuesta se perdió; no hay retry automático del comando o del SDK.
- El IT de contención valida la cancelación real PostgreSQL SQLSTATE 57014. Spring la traduce
  en este recorrido como DataAccessResourceFailureException; el contrato interno normalizado
  no depende del subtipo del driver.
- El failpoint de pérdida de acknowledgement ejecuta primero un commit real y después falla:
  la exposición y el intento sobreviven, un replay no autoriza otro envío y la recuperación
  conserva fondos como UNKNOWN. Una excepción no demuestra que la transacción no ocurrió.
- Las carreras de confirmación y liberación conservan un solo evento terminal. Los claims
  vencidos no cobran ni liberan exposición; los HELD nunca despachados sí se recuperan.
- Identidad repetida con fingerprint distinto, cambio de cuenta/cohorte, retry con identidad
  física nueva y evidencia tardía de un candidato anterior tienen regresiones independientes.
- AccountOpening limita precisión, escala y referencia a los límites ya definidos en SQL;
  no agrega un importe ni una política de corte de producción.
- La telemetría de rechazos usa únicamente comando y motivo tipados. No modifica la transición,
  no repite liquidaciones y no registra mensajes de excepciones ni identidades.

No se incorporaron AiBalanceGuard, el piso conectado a CourseBudgetService, los contratos de
Tutor ni los tests HTTP de #7903. Son piezas de integración que necesitan alcance específico,
no correcciones ausentes del ledger interno. El worktree ce6019a4 permanece intacto.

### Próximas subfases y condiciones

1. Revalidar e integrar el baseline develop mediante una operación Git expresamente autorizada;
   revisar GatewayExecutor, telemetría y migraciones junto con #181/#182/#184.
2. Acordar G177 con Calibración: recurso limitado, autoridad de admisión por función/día,
   identidad y consumo físico canónicos. F5 sigue bloqueada.
3. Coordinar el piso de asignaciones y la identidad autenticada con sus dueños. Solo entonces
   probar asignación V91 concurrente con reservas a través del servicio administrador.
4. Diseñar la conexión de observación en la frontera Gateway, sustituyendo el writer legacy
   para ese mismo intento. No habilitar simultáneamente dos escritores ni retries ocultos.
5. Resolver pagadores, tarifas, cohorte de corte y política de incertidumbre con Producto
   antes de activar flags. K1 y ADR-027 continúan siendo propuestas.

La infraestructura independiente de F1–F4 no necesita imponer esas decisiones. Las siguientes
conexiones funcionales no se ejecutan por inferencia de esta consolidación.


### Revisión remota de compatibilidad — corte inicial

El develop observado contiene cambios en nueve rutas que también cambió esta rama:
LangChain4jModelAdapter y su test, DemoProviderAliasesConfigurationTest, los tres
ProviderAdapterNormalizationTest y los tres adapters OpenAI-compatible/Anthropic/Gemini.
La superposición de rutas no demuestra por sí sola conflicto textual, pero exige revisar
captura de usage, normalización, retries y deadline después de integrar el baseline.
No se afirma integración limpia sin ejecutar esa integración y sus gates.

V113 de develop agrega model_invocation_evidence con hashes de request/response y snapshot de
perfil para evaluación/calibración. No contiene tokens ni costo físico. No se copia ni se usa
como segunda autoridad económica; su invocation_id deberá correlacionarse al integrar esas
funcionalidades con los dueños. GatewayBudgetPort de #177 reserva y consume un hold por corrida
contra cuota agregada: el acuerdo G177 debe decidir cómo alimentarlo desde los mismos hechos
físicos, sin registrar/liquidar dos veces el consumo.

#182 permanece abierta en cb0773e2; sus V99/V100 colisionan con versiones ya presentes en
develop. #181 y #184 también están abiertas; la primera toca componentes del Gateway y requiere
regresión conjunta. Las versiones V138/V139 no aparecen en los PRs abiertos inspeccionados.
Nada de esta comprobación autoriza renumerar migraciones ajenas o mezclar esas ramas.


### Trazabilidad de los cuatro commits recientes de #7903

| Commit de origen | Evaluación selectiva |
|---|---|
| 7cae34e5 | Recuperada la clasificación de fallos JDBC/transaccionales. Retención de claims y locks ya tienen equivalente más estricto en S3. |
| d3916661 | Conservada la intención de las regresiones: casos adaptados al ledger y estados propios, sin copiar el fixture ni reservar otra vez en failover. |
| 8fe1bdb6 | No se transportan refactors de archivos antiguos; los gates se ejecutan sobre el diseño actual. |
| ce6019a4 | Su evidencia histórica se distingue de esta rama. No se heredan porcentajes, resultados ni un cierre de #7918. |

Los tres primeros bloques locales de consolidación son daea4735 (precio y persistencia),
05526251 (PostgreSQL aislado, cierres y recuperación concurrentes) y 195a2b6b (rechazos
observables). La evidencia final y sus limitaciones se guardan en economia-durable-pruebas.md.


### Revalidación final: #182 integrada durante los tests

A las 08:35:02 UTC del 15/10/2026 se integró #182; el fetch final resolvió origin/develop
a 2f4cf94ad42f968effae4a1aecc5f56e985fd10f, con HEAD de PR d68a8d1ce2d893c9a17cc772a4caf02ddb2d1fb9.
El corte 243c8c4e de la matriz anterior sigue siendo evidencia inicial, no estado remoto final.
Develop tiene ahora 181 commits exclusivos frente al baseline conservado de esta rama.
No hubo merge, rebase, cherry-pick ni actualización automática de la rama local.

| Versión | Borrador económico local | Migración integrada de Picco |
|---|---|---|
| V138 | gateway_economic_ledger_and_physical_attempts | provider_credentials_vault_and_scope |
| V139 | gateway_unknown_price_reconciliation | course_function_model_overrides |

La colisión es real y bloquea integrar/aplicar el esquema combinado. Las pruebas ejecutadas
validan únicamente las migraciones económicas sobre el baseline original en contenedores
descartables. No acreditan convivencia con las migraciones y código de #182.
Se propone acordar con Picco nuevas versiones para las migraciones económicas propias,
manteniendo inalteradas las integradas. No se reserva ni aplica una numeración unilateral.
No se usa out-of-order, repair ni se altera una migración ya integrada.

La V138 de #182 también agrega credential_id y credential_scope a ai_call_log. Antes de la
conexión física debe acordarse cómo el contrato de invocación entrega esa procedencia por
intento y cómo se conserva inmutable junto con el provider/deployment/modelo; una rotación
no debe reescribir el hecho histórico. No completar esos datos consultando la configuración
actual después de la llamada, porque podría haber cambiado. No duplicar la fila canónica.

Puertos vigentes revisados en remoto: ProviderSecretStorePort (SecretHandle),
ModelDeploymentPort (listEnabledForCourse) y CourseModelAssignmentPort (Assignment/Candidate).
Su implementación administrativa y Vault pertenecen a Picco. El Gateway económico solo
necesita el contexto resuelto para el intento; no debe reinterpretar secretos ni seleccionar
pagadores a partir del almacén de la key. Integrar el baseline y adaptar los puntos propios
requiere la subfase coordinada; no se copian las clases de #182 a esta rama.

ADR-027 sigue marcado Propuesto en el archivo remoto, aunque su PR está integrada. Describe
que todo consumo del curso afecte course_ai_budget y que una credencial COURSE no descuente
fondos globales. Esto requiere resolver su compatibilidad con Producto, el ledger de alumno/
curso y G177; no constituye autorización para activar esas políticas en este incremento.
Los flags permanecen apagados. La primera integración no debe convertir el alcance de la
credencial en una regla de pagador implícita.

PRs abiertas al cierre: #174, #181 y #184. No se contactó a sus dueños ni se modificaron sus
ramas. La coordinación de migraciones, contratos y pagadores queda registrada para la revisión
humana del siguiente bloque.
