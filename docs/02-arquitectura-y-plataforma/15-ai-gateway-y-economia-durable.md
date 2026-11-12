# 15 — AI Gateway interno y economía durable

## Fronteras económicas vigentes — cierre del 2026-10-27

La [separación de Créditos, API keys y consumo institucional](fronteras-economicas-creditos-y-api-keys.md)
define las fuentes actuales, matriz de pagadores y límites. El piso del comando absoluto
usa obligaciones del ledger, sin convertir costo físico en deuda. Tutor personal conserva
fallback seguro y detiene resultados inciertos; la reconstrucción diaria excluye personales
y ONNX local. No cambian contratos, tarifas, permisos ni activación. Los apartados de
incrementos anteriores conservan su corte histórico, incluido el mínimo mixto anterior.

## Fronteras transaccionales y recuperación de consumidores

El cierre de robustez separa claim durable, invocación sin transacción del consumidor y
finalización corta con fencing. No se suspende una transacción que todavía retenga locks
para eludir la guarda del ledger. El agente confirma deduplicación y outbox juntos;
evaluación conserva su claim inicial en la cola existente y comprueba el lease para cada
fase de persistencia. El marcador Kafka posterior puede repetirse sin otra inferencia.

RAG reindexado incorpora V185 (token/expiración en chunks) y compara contenido, modelo y
documento activo antes de aplicar vectores. Los trabajos de material reutilizan
`next_attempt_at` como generación monotónica al reclamar; el heartbeat no modifica esa
generación. Un worker reemplazado no finaliza, reencola ni limpia recursos del nuevo.
La subida confirma documento, páginas, calidad, chunks y replay en su fase final, no
mantiene una transacción durante embeddings. Benchmark reclama idempotencia antes de IA.

La [matriz F01–F29](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/robustez-flujos-gateway.md)
contiene diagramas, garantías, pruebas seleccionadas y límites. El
[contrato de errores](../contracts/equipos/manejo-errores-ia.md) distingue saldo estudiantil,
cuotas operativas y capacidad/facturación del proveedor. Ninguna de estas correcciones
activa flags, cambia tarifas o certifica un despliegue.

## Proyección de Créditos — CREDITS_V1

Las lecturas aditivas 4.14.0 convierten el estado USD canónico a Créditos en backend
(100.000 por USD), sin otra wallet, migraciones ni cambios de admisión. STUDENT tiene
DTO propio sin USD; ADMIN puede consultar política y vínculos físicos/financieros.
Las lecturas usan snapshots MVCC cortos, sin locks de cohorte; la auditoría ADMIN es
obligatoria. PROFESSOR obtiene una proyección aditiva de su cohorte y alumnos,
con Créditos y USD, previa autorización de lectura en Courses y auditoría obligatoria.
Incluye todos los scopes de credencial y dominios registrados, sin equiparar costo
físico con cargo estudiantil. Las APIs monetarias anteriores se conservan. Ver el
[contrato](../contracts/equipos/creditos-estudiantes.md) y la
[decisión](../registro/2026-10-23-creditos-estudiantiles.md).
Este incremento de rama no acredita despliegue, aceptación frontend ni E2E.

Estado: cierre de integración reconciliado con develop `c3ccc049b`, incluidas #274, #276 y #282,
sobre las garantías de #230, #252, #257 y #265.
Las correcciones de esta rama no constituyen un despliegue ni una E2E acreditada.
Las evidencias previas de #211 son históricas y no acreditan este incremento; ver la matriz vigente.
La infraestructura económica existe y sus flags están apagados. Este documento no aprueba
una activación general ni un acuerdo F5/F7. Las políticas de pagador aprobadas por Facu
se registran en el runbook; la tarifa/destino concretos y el despliegue requieren validación.

## Recorrido de lectura y fuentes

**Ampliación prospectiva 2026-10-20:** el ledger canónico incorpora PROVIDER_COST y presupuesto
individual para Tutor, conservando FIXED. La admisión envuelve clasificador, retrieval y
generación; cada invocación posee operación hija, sin compartir una autorización entre ramas
concurrentes. `ProviderCostScope` transporta capacidad explícita a workers y la restaura al
salir; el ledger rechaza despachos de raíces cerradas/vencidas. `ai_call_log` sigue siendo el
único hecho físico y la liquidación de su evidencia ocurre en la misma transacción JDBC.

Los estados HELD/EXPOSED/CONFIRMED/RELEASED históricos no cambian: en PROVIDER_COST,
CONFIRMED indica resolución financiera de la operación hija, no validez pedagógica. La
evidencia parcial/UNKNOWN conserva retenciones; cierre de solicitud solo libera su sobre
no utilizado. Los detalles de saldo, locks, inicialización, migración V165 y activación OFF →
OBSERVE → ENFORCE están en el [estado económico y runbook](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable.md).
Las secciones históricas de tarifa fija no deben interpretarse como política del nuevo modo.

**Ampliación multidominio 2026-10-21 (integrada en #257; despliegue no acreditado):** `MultidomainBudgetGate`
reutiliza PROVIDER_COST con namespaces independientes para RAG y agente. La cuenta es la
misma del alumno/cohorte; las operaciones hijas y los intentos no comparten identidad física.
Nuevos flujos requieren `LLM_GATEWAY_ECONOMY_MULTIDOMAIN_FLOWS` explícito, vacío por defecto,
además de ENFORCE y la cohorte autorizada. No cambia el selector económico histórico de Tutor.

El agente verifica delegación e inscripción antes del replay y reserva antes del retrieval.
V166 conserva las menciones históricas sin fingerprint: en enforcement no son evidencia
suficiente para repetir una respuesta; un token de procesamiento impide que otro worker la
finalice. RAG verifica propietario antes del historial/replay y evita caché conversacional
compartida. La corrección 4.13.1 conecta el guard HTTP estudiantil existente: solo servicio
M2M confiable, scope y delegado explícito coincidente con learner_id, más inscripción activa
en Courses. El docente conserva su acceso y no imputa al alumno del body. No habilita acceso
humano estudiantil general ni modifica permisos ADMIN. RAG_CHAT continúa opt-in y OFF por defecto.

**Composición local/personal (cierre 2026-10-22):** el SPI declara si el modelo efectivo
es cómputo no facturable en proceso; el valor por defecto es false. Solo ONNX con motor
OnnxTextEmbedder y modelo cargado coincidente lo acredita. Un transporte remoto, una URL
local o la falta de precio no lo hacen. Esos embeddings conservan su hecho físico sin
crear retenciones financieras ni tarifas ficticias; los demás despachos exigen bindings.

Tutor anticipa la activación personal únicamente para no reservar la respuesta del sistema
que quizá no se ejecute. Clasificador/retrieval del sistema conservan sus reservas. M1
revalida la activación personal al despachar y el fallback obtiene capacidad adicional
atómicamente del mismo ledger. USER queda fuera del débito del alumno conforme a #265.
Esto no convierte el tope personal observado en una reserva concurrente garantizada.

La elegibilidad filtra la cadena administrativa por cotización específica, revisión activa,
suspensión económica y capacidad. La vista de capacidad no autoriza gasto: begin/authorize
mantienen el lock y la comprobación atómica. V167 almacena suspensión por key/revisión;
solo códigos explícitos de cuota económica la activan, no cualquier 429. Una inferencia
administrativa exitosa puede reabrir mediante CAS y auditoría; ni alumnos, ni caché, ni
listado de modelos levantan una suspensión. El flag de disponibilidad permanece OFF.
El breaker incluye la revisión pública de la credencial para aislar rotaciones.

Los scopes institucionales suspenden explícitamente la capacidad del alumno y la restauran
al salir: moderación, evaluación, calibración y plataforma conservan registro físico pero no
consumen su saldo. Las métricas separan credencial, preparación y proveedor, sin secretos.

Esta es la entrada arquitectónica del AI Gateway de llm-service. Para continuar:

| Necesidad | Fuente única del detalle |
|---|---|
| Red, identidad y API Gateway externo | [Gateway y discovery](06-gateway-y-discovery/README.md) |
| Configuración administrativa, Vault y modelos por curso | [Diseño de #182](14-api-keys-vault-y-modelos-por-curso.md) |
| Invariantes, persistencia y estado del incremento | [Economía durable EP-02](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable.md) |
| Operar, diagnosticar y recuperar con autorización | [Runbook](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/runbook-ai-gateway.md) |
| Tests, comandos, resultados y límites de la evidencia | [Matriz de pruebas](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable-pruebas.md) |
| HTTP y eventos públicos | [Contratos vigentes](../contracts/README.md) |

Ante una discrepancia manda [la precedencia documental](../00-gobierno-y-evolucion/01-fuentes-de-verdad-y-convenciones.md).
Los diagramas describen conexiones existentes; las conexiones futuras se marcan expresamente.
El código de esta rama todavía no representa una release ni un despliegue.

## 1. Ubicación en la plataforma

El **API Gateway externo** recibe HTTP, valida identidad y enruta entre microservicios.
El **AI Gateway interno** es un conjunto de clases Java dentro de llm-service que ejecuta una
invocación de IA con sus controles técnicos. No es un microservicio ni una ruta HTTP nueva.
Kafka y Eureka son infraestructura de plataforma; no son una cola de liquidación económica.

```mermaid
flowchart LR
  Client["Frontend o servicio consumidor"] --> API["API Gateway externo"]
  API --> Web["Controllers privados de llm-service"]
  Bus["Kafka: eventos de plataforma"] --> Worker["Workers funcionales de llm-service"]
  Web --> UseCases["Casos de uso internos"]
  Worker --> UseCases
  UseCases --> AI["AI Gateway interno"]
  AI --> Providers["APIs de proveedores externos"]
  AI --> DB[("PostgreSQL propio")]
  AI --> Secrets["Puerto de secretos existente"]
  Secrets --> Vault["Vault de plataforma"]
  Service["llm-service"] -. "registro" .-> Eureka["Eureka"]
  API -. "descubrimiento" .-> Eureka
```

El Gateway ejecuta candidatos, controla presupuesto legacy, breaker, timeouts, validación técnica,
uso y evidencia económica propia. Cada módulo conserva su validación pedagógica, moderación,
ingesta, autorización funcional y contratos. La administración de modelos y secretos pertenece
al equipo de Picco. Los accesos síncronos a otros microservicios continúan por el API Gateway.

## 2. Componentes reales y capas

Las rutas siguientes son relativas a `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/`.

| Componente | Responsabilidad y ubicación |
|---|---|
| [ModelInvocationService](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/ModelInvocationService.java) | Configuración por función/curso, cadena TUTOR y CODE_AGENT, validación y correlación raíz |
| [GatewayExecutor](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/GatewayExecutor.java) | Decoración de un intento concreto; delega los perfiles legacy y TUTOR |
| [TutorOperation](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/TutorOperation.java) | Reloj monotónico, deadline global, límites compartidos de candidatos/intentos |
| [InvocationFailurePolicy](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/InvocationFailurePolicy.java) | Matriz pura STOP/NEXT_CANDIDATE y efecto de disponibilidad para TUTOR |
| [ProviderBreakers](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/ProviderBreakers.java) | Breaker local por proveedor:credencial (#205); un permiso HALF_OPEN |
| [AiCallScope](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/AiCallScope.java) | Dominio, curso y usuario; captura/restaura MDC y contexto físico al crear workers |
| [ProviderInvocationGateway](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/ai/ProviderInvocationGateway.java) | Credencial efectiva, resolución de secretos, validación del adapter y entrada al Provider SPI |
| [PhysicalProviderCall](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/ai/PhysicalProviderCall.java) | Frontera después de secretos/validate y antes de entrar al adapter físico |
| [GatewayPhysicalAccounting](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/economy/GatewayPhysicalAccounting.java) | Sesión durable conectada; evidencia temprana/tardía; ningún cargo lógico |
| [GatewayEconomicExecutor](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/economy/GatewayEconomicExecutor.java) | Orquestador lógico conectado opt-in a la invocación principal de Tutor; sin política comercial productiva |
| [JdbcEconomicLedgerAdapter](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/persistence/economy/JdbcEconomicLedgerAdapter.java) | Implementa EconomicLedgerPort y PhysicalAttemptPort sobre la misma base/bitácora |
| [EconomicTelemetry](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/economy/EconomicTelemetry.java) | Contadores diagnósticos acotados, sin identidades personales en etiquetas |

Los Provider SPI viven en `provider-spi`; los adapters instalados se descubren mediante
`ProviderRegistry`. `LangChain4jModelAdapter` traduce el puerto de texto; `DeploymentEmbeddingAdapter`
y `EmbeddingInvocationService` atienden embeddings. `ProviderReply.reportedUsage` conserva
conteos ausentes o parciales. Los adapters no eligen pagador ni tarifa lógica.

```mermaid
flowchart TB
  Caller["Caso de uso o worker"] --> App["ModelInvocationService / EmbeddingInvocationService"]
  App --> Exec["GatewayExecutor"]
  Exec --> Obs["GatewayPhysicalAccounting: conectado, opt-in"]
  Core["GatewayEconomicExecutor: sesión lógica opt-in"] --> Ports["EconomicLedgerPort / PhysicalAttemptPort"]
  Obs --> Ports
  Ports --> JDBC["JdbcEconomicLedgerAdapter"]
  JDBC --> PG[("PostgreSQL / ai_call_log")]
  Exec --> ModelPort["ModelInvocationPort / EmbeddingPort"]
  ModelPort --> Adapter["Adapters de modelo"]
  Adapter --> Invocation["ProviderInvocationGateway"]
  Invocation --> SPI["Provider SPI / ProviderRegistry"]
  SPI --> Provider["Adapter del proveedor"]
  Domain["domain.ai.economy: identidades, estados, evidencia"] -. "invariantes" .-> Core
  Domain -. "invariantes" .-> JDBC
```

Las transacciones económicas son comandos JDBC separados, REQUIRES_NEW y con cota de query de
dos segundos. El adapter rechaza una transacción ambiental ajena; ninguna transacción permanece
abierta alrededor del proveedor. La cota SQL no garantiza por sí sola el tiempo de conexión/commit.
Los locks por cohorte y por operación física coordinan instancias distintas; los ThreadLocal,
breakers y el presupuesto legacy siguen siendo locales a cada JVM.

## 3. Invocación, selección y resiliencia

### 3.1 Flujo completo con observación habilitada en un fixture autorizado

```mermaid
sequenceDiagram
  participant C as Consumidor
  participant M as ModelInvocationService
  participant G as GatewayExecutor
  participant W as Worker propagado
  participant P as ProviderInvocationGateway
  participant D as PhysicalAttemptPort/PostgreSQL
  participant A as Adapter del proveedor
  C->>M: función, contexto, plazo
  M->>M: configuración, candidato elegible y root de operación
  M->>G: Spec del candidato
  G->>G: budget, breaker, sesión física
  G->>W: captura AiCallScope y MDC
  W->>P: invocación resuelta
  P->>P: resolver secreto y adapter.validate
  P->>D: prepare(id estable, destino, precio, deadline)
  D-->>P: commit y autorización nueva
  P->>A: invoke / stream / embed
  A-->>P: respuesta y usage opcional
  P->>D: record(uso y evidencia)
  P-->>G: resultado técnico
  G->>G: validar respuesta
  G->>D: finish(VALID o INVALID)
  G-->>M: resultado o señal normalizada
  M-->>C: salida del perfil
```

Una preparación fallida o un replay nunca conceden permiso de red. Un fallo Vault anterior al
adapter no representa gasto físico. Si se pierde el acknowledgement del commit se conserva la
posibilidad de intención durable, sin reenviar. Con observación apagada se conserva el camino
legacy; no se llama al puerto económico. No se guarda contenido de prompts ni respuestas.

### 3.2 Principal y respaldos

El perfil de ejecución de esta sección rige para `TUTOR` y para `CODE_AGENT` (agente de código, niveles `ASSISTED` y
`AGENT`), cada uno con estado propio: cadena, `TutorOperation`, breaker, cupos por (organización, función), límite
diario y contabilidad. `CODE_AGENT` no hereda del Tutor: sin modelo asignado queda deshabilitado.

```mermaid
flowchart TD
  F["Función y courseCohortId"] --> O{"¿El puerto devuelve configuración del curso?"}
  O -->|sí| Course["Configuración del curso"]
  O -->|no| Global["Configuración global"]
  Course --> Enabled{"¿Función habilitada?"}
  Global --> Enabled
  Enabled -->|no| Disabled["Rechazar configuración deshabilitada"]
  Enabled -->|sí| Profile{"Perfil"}
  Profile -->|TUTOR| Chain["Cadena ordenada: principal, respaldo 1, respaldo 2"]
  Chain --> Limit{"¿Quedan candidato, plazo y capacidad de intento?"}
  Limit -->|no| Stop["Finalizar con error"]
  Limit -->|sí| Eligible{"¿Deployment elegible y acceso permitido?"}
  Eligible -->|sí| Attempt["Ejecutar candidato concreto"]
  Eligible -->|no| Next["Avanzar al siguiente candidato declarado"]
  Next --> Limit
  Attempt --> Decision{"Resultado / política"}
  Decision -->|válido| Done["Devolver resultado"]
  Decision -->|NEXT_CANDIDATE| Next
  Decision -->|STOP| Stop
  Profile -->|EVALUATOR| Single["Un deployment resuelto; sin failover"]
  Profile -->|otros| Legacy["Política legacy de la función"]
```

`ModelCandidateChainPort` y `ModelCandidateEligibilityPort` aportan la cadena y elegibilidad;
`RoutingObservability` registra el recorrido. La observación física no cambia prioridades,
overrides, calibración o habilitación. Una configuración devuelta pero deshabilitada se
rechaza; no se elude recurriendo a la global. No existe fallback silencioso de un secreto COURSE a
GLOBAL. Después de ACCESS_DENIED, TUTOR exige proveedor y referencia de credencial independientes.
`FallbackInvocationExecutor` conserva la exclusión explícita de EVALUATOR.

### 3.3 Circuit breaker y failover

```mermaid
stateDiagram-v2
  [*] --> CLOSED
  CLOSED --> OPEN: tasa de fallos alcanza umbral
  OPEN --> HALF_OPEN: transcurre open wait y llega solicitud
  HALF_OPEN --> CLOSED: respuesta válida para disponibilidad
  HALF_OPEN --> OPEN: fallo de disponibilidad
  HALF_OPEN --> HALF_OPEN: señal ignorada libera permiso
```

El breaker es por proveedor:credencial y local a la instancia; sin credencial mantiene el identificador legacy.
El selector, separado del breaker, decide
si corresponde probar otro candidato. Timeout/transporte/fallo de proveedor permiten avance
sujeto a deadline; 429 no se convierte en caída ni cooldown. Respuesta inválida, guardarraíl
económico, cancelación y límites producen STOP en TUTOR. RETRY_SAME permanece una extensión
sin emisión en la matriz TUTOR actual; los retries legacy explícitos conservan su propio perfil.
`TutorTimedCall` y `LegacyTimedCall` aplican timeout e interrupción: cancelar la espera no prueba
que el proveedor haya cancelado una petición ya recibida. La regresión HALF_OPEN comprueba
devolución de permiso si la admisión económica falla antes del worker.

## 4. Economía: cuatro conceptos y dos identidades

| Concepto | Autoridad y significado |
|---|---|
| Costo físico | Evidencia del proveedor, tokens, snapshot y calidad por intento; ai_call_log canónico |
| Presupuesto operativo | Admisión por función/período. GatewayBudget legacy y recurso persistente de #177 requieren acuerdo G177/F5 |
| Saldo lógico | Capacidad de cuenta STUDENT/COURSE: asignaciones existentes, corte histórico y retenciones propias |
| Tarifa lógica | Importe/versionado explícitos de una operación lógica; política y valores oficiales pendientes |

No se introducen créditos de plataforma. Una operación lógica puede tener varios intentos
físicos; cada intento puede costar aunque la operación lógica no confirme. La credencial
identifica al pagador comercial; no selecciona la cuenta lógica.

```mermaid
flowchart LR
  Op["Operación lógica"] --> A["Intento físico A"]
  Op --> B["Intento físico B"]
  A --> Facts[("ai_call_log: hechos físicos")]
  B --> Facts
  Admission["Presupuesto operativo: admisión"] -. "coordinación G177 pendiente" .-> Op
  Balance["Saldo y tarifa lógica"] --> Reserve["Una reserva lógica"]
  Reserve -. "integración funcional desactivada" .-> Op
  Facts -. "evidencia compartida; no doble liquidación" .-> Admission
  Facts -. "resultado técnico para confirmar" .-> Reserve
```

#177 contiene `GatewayBudgetPort`, `gateway_budget_policies` y `gateway_budget_reservations`
(V105), con agregado por función/día UTC y correlación opcional con corrida. No es exclusivamente
una bolsa privada por corrida. El núcleo económico de esta PR no reutiliza esas tablas para
saldo ni crea otra autoridad equivalente; F5 sigue pendiente de acuerdo con su responsable.
`GatewayBudget.check/record` no es una reserva distribuida atómica: su carrera permanece fuera
de este incremento y no se presenta como resuelta.

### 4.1 Intento físico y fuente canónica

```mermaid
stateDiagram-v2
  [*] --> AUTHORIZED: prepare confirmado antes del adapter
  AUTHORIZED --> OBSERVED: llega evidencia
  AUTHORIZED --> UNKNOWN: recoverPhysical tras vencimiento
  UNKNOWN --> OBSERVED: evidencia tardía
  OBSERVED --> OBSERVED: refinamiento compatible e idempotente
```

`attempt_state` y `outcome` son ejes distintos. OBSERVED significa que se guardó evidencia,
que todavía puede tener outcome UNKNOWN o TIMEOUT; no significa costo exacto ni éxito lógico.
LEGACY identifica filas previas o del escritor anterior y no es un destino permitido de downgrade.

La identidad durable es `ai_call_log.id`; `gateway_operation_id` agrupa candidatos y
`attempt_sequence` ordena intentos. `economic_operation_id` solo existe cuando hay ledger
lógico. V146 amplía la misma tabla, V147 permite resolver un precio inicialmente desconocido
con evidencia histórica, y V148 protege `credential_id/credential_scope` existentes en #182.
El índice por secuencia y el índice parcial AUTHORIZED impiden autorizaciones físicas paralelas
de una misma operación. Un replay de prepare devuelve false: jamás equivale a permiso de envío.

Se registra proveedor/modelo/deployment y credencial realmente resueltos, sin secreto ni
referencia privada de Vault. La fila no guarda una copia de la versión del secreto.
Con observación activa `GatewayUsageLog` conserva diagnóstico y métricas, pero no inserta por
`AiCallLogWriter`; la escritura canónica es síncrona. Con el flag apagado continúa el writer
legacy, cuya cola puede perder observaciones. Ninguna métrica reemplaza el hecho durable.

`TokenUsage` distingue REPORTED, ESTIMATED y UNKNOWN. Un cero reportado es distinto de ausencia;
un reporte parcial conserva su null. Sin conteos se usa estimación chars/4 explícitamente
etiquetada. El contrato legacy de embeddings usa cero como ausencia y se etiqueta estimación.
`PriceSnapshot` conserva tasas por mil, origen y vigencia; precio desconocido o uso insuficiente
dejan `cost_usd=NULL`. CALCULATED significa cálculo con tokens reportados y precio de catálogo,
no una factura conciliada del proveedor. Los errores o timeouts no fuerzan costo cero.

### 4.2 Reserva y liquidación lógica: conexión técnica desactivada

La invocación principal de Tutor pasa por GatewayLogicalInvocation cuando su función está
expresamente habilitada. Reutiliza la clave y fingerprint de TutorInteractionService y la
identidad autenticada. No abarca el clasificador, retrieval, agente o chat RAG por compartir
ModelFunction.TUTOR. La unidad técnica de esta conexión no aprueba una unidad comercial.

GatewayEconomicPolicyPort no tiene implementación productiva. Las políticas sintéticas de tests
aportan cuenta, tarifa e importe explícitos; no son defaults de negocio. Los dos flags económicos
siguen false y llm.gateway.economy.enabled-functions es una lista vacía por defecto. Habilitar
charging sin observación es configuración inválida. Una función seleccionada sin política única,
identidad, apertura histórica o modo AI_ENABLED no puede autorizar un despacho protegido.

Una GatewayLogicalSession vive alrededor de toda la cadena. GatewayPhysicalAccounting conserva
el intento y el snapshot existentes, pero elige exclusivamente prepare físico o authorize lógico.
El commit de autorización ocurre después de resolver secretos y validar la credencial. Se confirma
contra el ganador VALID dentro del plazo; las respuestas tardías solo refinan evidencia.
Una pérdida de acknowledgement conserva EXPOSED y nunca permite otro envío por replay.
HELD se libera ante fallo solo si no se intentó autorizar; un fallo de liberación conserva la
evidencia original y queda sujeto a recuperación. No hay devolución automática de EXPOSED.

LogicalBalanceGuard protege, opt-in, las asignaciones y el total del curso bajo el lock y
transacción administrativos existentes. El mínimo lógico es histórico más HELD/EXPOSED/CONFIRMED,
sin RELEASED; no suma otra vez los costos físicos. El mínimo informativo anterior se conserva.
JdbcLogicalBalanceFloorAdapter participa de esa transacción y no abre REQUIRES_NEW.

```mermaid
sequenceDiagram
  participant F as GatewayLogicalInvocation (Tutor)
  participant E as GatewayEconomicExecutor
  participant L as EconomicLedgerPort
  participant A as GatewayPhysicalAccounting
  participant P as Callback del proveedor
  F->>E: executeOperation(términos explícitos, plazo, cadena)
  E->>L: reserve
  L-->>E: HELD y claim nuevo
  E->>A: cadena existente, admisión y deadline
  A->>L: authorize(claim, intento tras validar credencial)
  L-->>A: EXPOSED y permiso nuevo, commit
  A->>P: ejecutar fuera de transacción
  P-->>A: resultado y uso
  A->>A: extraer uso y validar resultado
  A->>L: record(VALID)
  A-->>E: resultado y ganador válido
  E->>E: comprobar deadline antes de confirmar
  E->>L: confirm(claim, intento VALID)
  L-->>E: CONFIRMED, un cargo
```

El diagrama muestra la rama válida: ante fallo de proveedor o validación se guarda evidencia
y se propaga el error sin confirmar. Un deadline agotado también impide confirmar.
Este diagrama no describe un cobro habilitado en Tutor ni en otro módulo. Los flags y términos
explícitos se exigen antes de usar el núcleo. No se debe envolver una invocación ya observada
con otro wrapper que vuelva a preparar o registrar el mismo intento: la futura integración
debe coordinar ambos puertos sobre una identidad común.

La clave lógica es `(caller, operation, idempotency_key)`; fingerprint, cuenta, importe,
tariff_version, función y atribución son inmutables. El replay no entrega otro claim vivo.
`EconomicClaim` contiene operación, token y generación: la generación anterior no autoriza
despacho ni confirmación. Las reservas compiten bajo lock PostgreSQL por cohorte y fila;
se comprueba la capacidad vigente también antes de un nuevo despacho.

```mermaid
stateDiagram-v2
  [*] --> HELD: reserva concede capacidad
  HELD --> HELD: lease vencido, nuevo token y generación
  HELD --> EXPOSED: authorize crea intento
  HELD --> RELEASED: sin exposición, release o recuperación
  EXPOSED --> EXPOSED: incertidumbre, no liberar por TTL
  EXPOSED --> CONFIRMED: intento VALID y claim vigente
  EXPOSED --> RELEASED: reconciliación explícita con evidencia
  CONFIRMED --> [*]
  RELEASED --> [*]
```

El nombre real del estado retenido expuesto es **EXPOSED**; no existe una reserva UNCERTAIN en
este modelo. UNKNOWN pertenece al intento físico. CONFIRMED sigue descontando capacidad como
cargo definitivo; RELEASED deja de descontarla. La confirmación repetida del mismo ganador y
la liberación repetida antes de despacho son idempotentes en el adapter, sin nuevos eventos
monetarios. Las constraints y triggers complementan, sin sustituir, los locks/transacciones.

### 4.3 Crash, timeout y recuperación

```mermaid
flowchart TD
  Failure["Crash, timeout o respuesta de commit perdida"] --> Held{"¿HELD sin autorización física?"}
  Held -->|sí, vencido| Release["recover: RELEASED"]
  Held -->|no| Physical{"¿AUTHORIZED vencido?"}
  Physical -->|sí| Unknown["recoverPhysical o recover: intento UNKNOWN"]
  Physical -->|no| Inspect["Inspeccionar evidencia y estado"]
  Unknown --> Retain["Si hay ledger, EXPOSED retiene; no reenviar"]
  Retain --> Late{"¿Llega evidencia tardía?"}
  Late -->|sí| Refine["record: refinar misma identidad"]
  Late -->|no| Reconcile["Reconciliación explícita pendiente de autorización"]
  Refine --> Reconcile
```

`EconomicRecovery` recupera HELD vencidos y conserva EXPOSED; `StandalonePhysicalAttempts.recover`
procesa pendientes físicos sin cuenta. Sin cuenta lógica no hay retención monetaria que liberar.
Los lotes están acotados a 1–500; no hay scheduler ni ruta
pública nuevos. `reconcile` exige generación y referencia, operación EXPOSED vencida y una
resolución explícita. `reconcilePrice` solo resuelve precio desconocido, no liquida saldo.
Una respuesta tardía puede mejorar tokens/precio sin habilitar confirmación con claim vencido.
No hay garantía de exactamente un envío HTTP: SDKs, red y proveedor pueden producir efectos
no observables por el Gateway. La recuperación no reenvía automáticamente.

## 5. Configuración por curso, secretos y ownership

```mermaid
flowchart LR
  Scope["AiCallScope.courseCohortId"] --> Select["Configuración por función/curso"]
  Select --> Deployment["Deployment elegido por reglas existentes"]
  Deployment --> Credential["Credencial efectiva GLOBAL, COURSE o USER"]
  Credential --> SecretPort["ProviderSecretStorePort"]
  SecretPort --> Store["Implementación Vault existente"]
  Store --> Material["Material solo en memoria"]
  Material --> Validate["adapter.validate"]
  Validate --> Durable["prepare: id/scope de credencial, sin secreto"]
  Durable --> Send["Adapter del proveedor"]
```

Las referencias de credencial se toman del destino resuelto; no de un header de cliente.
La correlación económica admite request_id hasta 200 caracteres desde V157 y traceparent
hasta 255. Se conserva el identificador completo del contrato transversal sin modificarlo.
La propagación a workers usa `AiCallScope.propagate` y restaura el contexto anterior incluso
si falla el callback. Un worker creado antes de esa frontera necesita propagación explícita
de su dueño. No se modifican secretos, rotación, ABM, elegibilidad ni activación por curso.
La activación del evaluador por calibración de #186 es código del baseline, no de esta PR.

| Integración / dueño funcional | Recorrido actual comprobado por lectura | Contexto necesario y siguiente acuerdo |
|---|---|---|
| Tutor / equipo Tutor | TutorInteractionService abre AiCallScope y usa ModelInvocationService TUTOR | Invocación principal conectada opt-in con identidad original; pagador/tarifa solo mediante política explícita, sin valores productivos |
| RAG / equipo RAG | RagChatService usa TUTOR; EmbeddingInvocationService para vectores, también reindexado | Curso/dominio y trazas por cada worker; atribución y ledger funcional requieren su dueño |
| Evaluador / equipo Evaluador | AttemptEvaluationService usa perfil EVALUATOR dedicado | Curso/alumno y versión de perfil; conservar deployment único, acordar tarifa/cuenta |
| Calibración / equipo Calibración | CalibrationProviderAdapter abre una sesión física por intento de #206, sin GatewayExecutor | El parser existente de RealCalibrationExecutor refina el mismo intento a VALID/INVALID; cuota y reglas académicas intactas |
| Moderación / equipo Moderación | #181 integrado: GatewayModerationClassifier envuelve LIVE, QUEUE y BATCH | ClassifierHttp prepara el intento antes de HTTP y captura uso antes del parser; sin identidad de credencial/deployment inventada |
| Generación / equipo Generación | GatewayQuestionModel usa GatewayExecutor; QuestionDraftProducer y DraftReviewService aportan atribución | Mantener selección global GENERATOR; cobro lógico no conectado; validación funcional pertenece al generador |
| Agentes / equipo Agentes | AgentMentionService usa AGENT si tiene fila propia y, si no, hereda TUTOR; RagQueryService usa embeddings | Curso/dominio agent y usuario válido; límites y permisos funcionales permanecen en su módulo |
| Courses / Tema 02 | Ports de membresía y modo IA, asignaciones/bolsa informativas existentes | Nunca consultar su DB; HTTP por API Gateway; piso lógico interno opt-in bajo el lock administrativo existente |
| Back Office / Tema 12 | Superficie administrativa existente y delegación al llm-service | Sin API pública nueva de ledger/reconciliación; acordar autorización y contrato antes de implementarla |
| Vault / Picco e Identity | ProviderSecretStorePort y almacenamiento existentes de #182 | Picco conserva ABM/selección; Identity opera Vault; F7 de débitos/reportes requiere coordinación |
| Streaming administrativo / Picco | Worker externo anterior al Gateway | Captura/restaura atribución, identidad física y MDC explícitamente; no implica activación general |

Los dueños indicados son roles funcionales: salvo los responsables identificados de Vault/ABM,
se debe confirmar la persona de contacto en el equipo/Taiga antes de acordar cambios.
No se deduce autorización de alcance del autor de un commit.

La observación solo cubre recorridos que abren su sesión en GatewayExecutor o en la frontera
específica de Calibración y alcanzan el adapter con contexto. Un fake o adapter alternativo que no atraviesa ProviderInvocationGateway
no prueba una llamada física real. Los fakes de test demuestran orquestación; los IT demuestran
SQL y conexiones reales. Una integración existente con IA no implica integración con saldo.

## 6. Estado del incremento y continuación

| Estado | Capacidad |
|---|---|
| Implementado | Puertos/modelos, ledger atómico, fencing, intentos durables, atribución, recuperación y métricas |
| Conectado, opt-in | Registro físico en GatewayExecutor, chat/stream/embeddings por la frontera Provider SPI |
| Probado | Invariantes de unidad y SQL, failover, timeout/tardío, rollback/commit incierto y migraciones; resultados por corte en la matriz |
| Desactivado deliberadamente | Observación y cargos por defecto; ninguna tarifa, débito o activación económica de producción |
| Conectado sin activar | Invocación principal de Tutor, sesión compartida y protección de asignaciones |
| Bloqueado externamente | G177/F5, pagadores/tarifas, aperturas históricas y contratos económicos públicos |
| Fuera del incremento | Administración nueva, Vault/ABM, CI compartida, despliegue/F8 y funcionalidades pedagógicas |

V141/V142/V145 ya están integradas en develop. Por coordinación explícita del usuario,
#190 utiliza V146–V148 y #205 ya integró sus cambios en V149–V152.
V157 amplía únicamente request_id de ai_call_log y gateway_economic_operations a 200 caracteres.
La ampliación fue autorizada explícitamente en el plan aprobado por el usuario (§4.8),
incluida la elección de la siguiente versión libre. La corrección integrada de #211 renumeró
V155 a V157 con SQL idéntico porque develop ya contiene V156; no autoriza otro DDL.
#210 ya integró V153–V154 y #209 integró V156. El upgrade que debe acreditarse es la cadena
conjunta hasta V157, en particular desde una base que ya aplicó V156; la matriz registra ese upgrade.
No se usa outOfOrder, repair ni se modifica historial persistente para salvar el orden.
Una base persistente que ya aplicó nuestra V155 requiere un análisis de compatibilidad propio;
renombrar el archivo en Git no resuelve ese historial y no se certifica su despliegue.
La base persistente del servidor de Picco ya recibió sus V146–V149: no se declara compatible
ni se despliega #190 sobre ella. El plan de integración/despliegue de ese entorno queda pendiente.
No se ha confirmado si versiones económicas anteriores se aplicaron en bases persistentes:
esas bases requieren inventario y un plan antes de desplegar; no usar out-of-order, repair
ni modificar SQL aplicado. La validación local no autoriza despliegue sobre ellas.

La apertura histórica es un corte explícito e inmutable con evidencia; no una importación
automática de todo ai_call_log. La capacidad deriva de asignaciones/bolsa vigentes y retenciones;
el módulo administrativo protege sus compromisos con balance-protection-enabled, independiente de nuevas admisiones. Esta protección
técnica no aprueba tarifas, agotamiento, presentación de saldo lógico ni una activación comercial.

La ronda siguiente debe acordar contratos y política antes de activar cargos lógicos,
unificar la autoridad operativa con G177, completar F7 y las integraciones funcionales.
Activar o desplegar necesita una autorización distinta. Ningún porcentaje de cobertura
ni flag técnico sustituye esa aprobación.

## 7. Cierre de consumos sobre el baseline integrado de #211

Base del incremento: develop `0dcddce82db90748ee9999c12ff0e1fff53c51d8`, posterior a
`2d31b05e4143b998d82d86cb3d1f22c5d1b8350c` (#211 mergeada); el avance intermedio #219 es documental.
#194, #216 y #218 seguían abiertas al iniciar este trabajo: no se copian sus ramas.
V157 ya pertenece al historial canónico integrado y no se modifica ni se agrega otra migración.

- Repartos: fingerprint v2 incluye cohorte sin cambiar el namespace idempotente. Un replay de
  hash histórico solo se acepta con evidencia append-only de exactamente esa cohorte y hash
  original idéntico. Una evidencia ausente, múltiple o un payload distinto devuelve conflicto.
  No se reescriben claves antiguas. Todas las lecturas del último reparto desempatan por `id`.
- Físico: los clasificadores HTTP de Moderación usan la sesión existente de M1, por función
  LIVE/QUEUE/BATCH. Capturan el modelo configurado, no la clave sintética del breaker; tokens
  parciales mantienen NULL y omni no inventa tokens. Sin una identidad administrada conocida,
  credential_id/deployment_id quedan NULL. No se activa M1 ni observación desde este cambio.
  La envoltura `GatewayModerationClassifier -> GatewayExecutor.run -> adapter especializado`
  ya fue incorporada por [#181](https://github.com/2026-P4-BE/tpi-llm/pull/181), aprobada por
  Facu y mergeada en `6e90c36d9402bb0997d498db6675476b8000f8bd`. `via-gateway=true` es el default
  de application.yml. No usa ProviderInvocationGateway: el SPI general de generación/embeddings
  no representa el endpoint especializado de moderaciones. Este incremento no cambia ese routing.
  No se encontró una excepción formal a AGENTS §3.3: el rollback `via-gateway=false` conserva
  un camino que omite M1 y debe coordinarse como deuda, no describirse como excepción aprobada.
  Unificar también el transporte/credenciales requiere diseño con Moderación/Picco y autorización;
  no se fuerza la API de moderaciones por el contrato de generación ni se modifica el flag aquí.
- El snapshot de modo IA se obtiene mediante CourseAiModePort antes de autorizar, fuera de las
  transacciones económicas. AI_ENABLED/NO_AI/UNKNOWN se guardan true/false/NULL. No es otra
  autorización ni una consulta a la base de Courses. GLOBAL/COURSE/USER conservan el destino real.
  Es metadata del primer despacho, no parte de la identidad idempotente. Un replay legítimo
  mantiene el snapshot original aunque el modo cambie; no actualiza la fila ni habilita otro
  despacho. Se siguen comparando id, secuencia, destino/credencial y precio; la observación
  independiente también compara operación y deadline. NULL no se normaliza a false: las
  consultas con filtro IA conservan desconocidos y excluyen solamente false explícito.
- VALID expresa validez técnica, no precio conocido. Un parser válido puede permitir confirmar
  términos lógicos explícitos aunque tokens/precio sean desconocidos; costo físico sigue NULL.
  Una respuesta sin ganador VALID sigue rechazando confirmación y mantiene EXPOSED. No se
  relaja esa regla para evitar el fallback del consumidor ni se despacha otra vez por replay.
- Calibración devuelve un callback interno asociado a su sesión original; su parser académico
  existente lo refina a VALID o INVALID. No se publican callbacks ni campos HTTP/eventos nuevos,
  ni se cambian scores, MAE, reservas, reintentos 429 o publicación de resultados.
  CalibrationProviderReply sigue siendo un envelope interno de ejecución, no un DTO para
  serializar/cachear/loguear: su callback retiene la sesión y participa de los métodos generados
  del record. Separar esa capacidad del dato queda como follow-up; no se rediseña Calibración aquí.
- Una operación lógica admite timeout positivo hasta 295 segundos, con lease solicitado de
  timeout + 5 segundos para cierre. No se trunca a cinco minutos; la sesión exige también el
  expiresAt real, además del reloj monotónico. El ledger mantiene su fencing y límite de 300 s.
  La comparación local de expiresAt usa el reloj JVM y presupone sincronización con PostgreSQL.
  Un skew hacia adelante puede rechazar conservadoramente antes; hacia atrás no extiende el
  lease efectivo, que la DB vuelve a comprobar con fencing. No se relaja ese control como fix menor.
- La configuración de cobro exige observación, protección de compromisos, funciones conectadas
  y exactamente una política que declare preparación para cada función. En el runtime actual
  solo TUTOR tiene consumidor lógico y no existe resolver productivo: intentar activar cargos
  sin él impide el arranque. Por solicitud se siguen validando cuenta, apertura, modo y términos.
- Recuperación técnica: GatewayEconomicRecoveryWorker es opt-in independiente de observación
  y admisión, para poder tratar backlog tras apagarlas. Dos fases de lotes acotados; no llama
  proveedores, no reconcilia dinero ni libera EXPOSED. Un reinicio no cambia esa semántica.
  Recovery ON exige un ScheduledAnnotationBeanPostProcessor existente: sin infraestructura
  @EnableScheduling el arranque falla explícitamente. No crea ni habilita schedulers nuevos.
  La aplicación principal ya declara @EnableScheduling; `llm.scheduling.enabled=false` no lo
  elimina por sí solo y no debe usarse como prueba de que todos los jobs están deshabilitados.
- Las métricas físicas se emiten una vez por sesión en la primera observación; refinamientos
  tardíos quedan en SQL, no vuelven a sumar costos en contadores. No son facturación ni una
  proyección completa de la evidencia final. El buffer `/admin/gateway/*` es local y distinto.
  finish también emite si no hubo callback de uso, solo tras una preparación durable. No cuenta
  sesiones nunca preparadas ni duplica la observación si hubo reply/reported/failure.
  Los reportes de uso vacíos/parciales refinan la evidencia local: un NULL posterior no borra
  tokens conocidos. La persistencia conserva su refinamiento canónico y costos desconocidos NULL.

S1 (ADMIN humano en solo usage/calls) y C1 (calidad económica en DTO públicos) permanecen propuestas
sin autorización: no se cambian guardas, DTO, OpenAPI ni AsyncAPI. Consumo ya acepta ADMIN humano
desde #215; usage/calls conservan su camino M2M. Ver contrato de Tema 12 y runbook para pruebas,
defaults, limitaciones y coordinación. Este incremento no autoriza despliegues ni cobros.
