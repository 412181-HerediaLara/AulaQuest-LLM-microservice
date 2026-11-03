# Economía de Créditos por partidas — estado vigente

Rama `feature/g03-credit-economy`, sincronizada con `develop`. Decisión:
[ADR-031](../00-gobierno-y-evolucion/adr/ADR-031-economia-creditos-por-partidas.md). Registro:
[2026-11-01](../registro/2026-11-01-economia-creditos-por-partidas.md). El recorrido completo de
B0–B9, con intentos fallidos, correcciones y logs, está en el
[historial](economia-creditos-por-partidas-historial.md). Este documento describe solo lo vigente.

**Nada está habilitado.** Las rutas v2 no se montan, ninguna cohorte está incorporada y no existe
integración comercial con Mercado ni con Accounting.

## Qué cambia

- Una sola bolsa por cohorte. ADMIN fija **su** contribución; los aportes docentes aprobados
  conservan identidad propia. El ledger USD sigue siendo la autoridad (`CREDITS_V1` = 100.000
  Créditos/USD). No hay otra wallet.
- Cada dólar de la bolsa tiene una fuente (`ADMIN`, `TEACHER`, `LEGACY_UNKNOWN`) y se reparte en
  partidas FIFO con antigüedad durable. Reservas y consumos se atribuyen a partidas en la misma
  transacción del ledger, y triggers diferidos verifican la conciliación al hacer commit.
- La congelación restringe solo el remanente de la fuente afectada. Una compra interna cubre deuda
  y reservas previas sin otro débito y protege solo el remanente no consumido.
- `PUT /admin/courses/{id}/ai-budget` conserva el total absoluto. En MANAGED con aportes docentes,
  cambiar el total responde `409 economic_contract_upgrade_required` sin escribir.
- La historia legacy entra a `TRACKING` con un corte explícito (`llm.credit_import_cohort`), sin
  inventar procedencia. Ningún GET ni migración incorpora cohortes.

## Arquitectura

| Capa | Piezas |
|---|---|
| `domain/ai/economy/credits` | `PurchaseApplication` (compra con deuda), `ProtectedAllocation` (piso y reducción), `CreditLotAllocator` (FIFO), `CreditDrawdown` (drenado ordenado de segmentos), `CreditFactDelta` (cómo un hecho canónico mueve su atribución). Sin Spring ni JDBC, con tests unitarios propios |
| `application/port/out` | `CreditProvenancePort`, `Funding*Port`, `CreditEconomyQueryPort`, `MarketCapacityPort`, `MarketPurchaseEvidencePort` |
| `adapter/out/persistence/economy/credits` | Adaptadores JDBC bajo el lock de cohorte; `CreditLedgerJournal` aplica las reglas de dominio a los hechos del ledger |
| `adapter/in/web` | `CreditFundingController`, `CreditEconomyController`, `CreditEconomyAuthorization`, `CreditEconomyAdvice`, `CreditEconomyResponses` |

Orden de locks: credencial → política → cohorte → fuentes, órdenes y lotes, siempre ordenados por
identificador. Las llamadas remotas (Users, Courses, Vault) ocurren fuera de las transacciones JDBC.

## Migraciones V201–V207

Ninguna se aplicó fuera de Testcontainers. Ninguna migración anterior cambia. Se desarrollaron
como V199–V203 y se renumeraron sin cambiar contenido, primero a V200–V204 cuando `develop` tomó
la V199 (después se sumaron las dos de la revisión) y luego, todas, a V201–V207 cuando tomó la V200.

| Versión | Qué hace | Lock al desplegar |
|---|---|---|
| V201 | 8 tablas nuevas, índices, inmutabilidad; columna opcional con FK en `provider_credentials` | Tablas nuevas; en `provider_credentials`, `ACCESS EXCLUSIVE` breve por `ADD COLUMN` sin default; la FK se verifica sobre una columna toda `NULL` en la tabla chica de credenciales |
| V202 | Corte explícito a TRACKING; triggers de tracking sobre presupuesto, asignaciones y ledger | Breve `SHARE ROW EXCLUSIVE` por `CREATE TRIGGER` |
| V203 | Hechos canónicos y constraint triggers de conciliación diferida | Igual que V202 |
| V204 | Respaldo y actores técnicos; recrea los `CHECK` de `student_ai_allocation` **`NOT VALID`** | `ACCESS EXCLUSIVE` breve, **sin escaneo** |
| V205 | Reemplaza la vista `credit_source_positions` | Solo la vista |
| V206 | Índice único parcial de compras (`credit_market_allocation_once`) | `SHARE` en `student_ai_allocation` durante un escaneo: bloquea solo escrituras de asignaciones, no lecturas ni tablas de inferencia |
| V207 | `VALIDATE CONSTRAINT` de los dos `CHECK` | `SHARE UPDATE EXCLUSIVE`: no bloquea lecturas ni escrituras |

`NOT VALID` es seguro porque los predicados nuevos solo amplían los de V165 (suman
`MARKET_PURCHASE`): toda fila existente ya los cumple, y V207 no puede fallar.
`GatewayEconomicUpgradeIT` verifica, desde 10 baselines y desde develop, que ambos `CHECK` quedan
validados y el índice es válido.

**V206 no usa `CREATE INDEX CONCURRENTLY`.** Con el lock transaccional por defecto de Flyway
(`postgresql.transactional.lock=true`), la conexión de Flyway queda *idle in transaction* y el
`CONCURRENTLY` espera para siempre su `virtualxid`; se reprodujo en Testcontainers. Usarlo exige
`spring.flyway.postgresql.transactional-lock=false` en todos los entornos y en los 22 tests que
llaman a Flyway directamente. Es un cambio transversal de cómo migra el servicio, y queda como
decisión del dueño.

## Contratos

- OpenAPI principal **4.43.0**, aditivo: el 409 del PUT legacy, `MARKET_PURCHASE` en
  `AiBudgetCredit.source` sin quitar orígenes y `$ref` a
  [`credit-economy.openapi.json`](../contracts/credit-economy.openapi.json). AsyncAPI sin cambios.
- Contrato propio v2 (rutas apagadas, sin consumidores):
  - identificadores `course_cohort_id`, `student_id` y `policy_version`, como el resto del contrato;
  - 500 `credit_internal_error` para datos inválidos o invariantes rotos, separado del 503
    `credit_store_unavailable`, que queda para fallas transitorias;
  - las versiones esperadas son obligatorias y no negativas: un campo omitido da 400, no 409;
  - `GET /funding/limits` exige `llm.funding-origin.read` (lectura) en lugar de
    `llm.funding-limits.write`.
- Aviso a consumidores en [creditos-estudiantes.md](../contracts/equipos/creditos-estudiantes.md).

## Habilitación y permisos

`llm.credits.http-enabled` no existe en la configuración: las rutas v2 no se montan. Exigen
identidad humana, organización, Courses y capacidades frescas de Identity, y rechazan principales
M2M aunque traigan roles. Las capacidades `llm.funding-admin.write`, `llm.funding.request`,
`llm.funding.approve`, `llm.funding-limits.write`, `llm.funding-backing.write`,
`llm.funding-origin.read` y `llm.market-capacity.write` **no existen** en el catálogo de Identity.
Sin ellas el guard falla cerrado. Detalle en
[credit-economy-authorization.md](../contracts/credit-economy-authorization.md).

`CreditEconomyAuthorization` consulta los permisos a Users en cada operación v2, sin caché, para
que una revocación rija de inmediato. Esa carga sobre Users tiene que acordarse con Tema 01 antes de
habilitar.

## Mercado interno (B7) y B8

B7 se mantiene, por decisión del usuario, con el esquema congelado a conciencia: cupos, órdenes,
reserva, entrega única, cancelación, incertidumbre y cierre, probados con PostgreSQL y fakes.
**No hay ningún llamador de producción ni integración comercial.** `JdbcMarketCapacity` falla
cerrado sin adaptador y `canReleaseClosedOffer` es `false`. Cuando exista el contrato real, todo
ajuste a `credit_market_caps`, `credit_market_orders` o `MARKET_PURCHASE` será una migración
nueva. Lo que falta de cada equipo está en
[requisitos a otros micros, sección D](../contracts/requisitos-a-otros-micros.md#d-requisitos-comerciales-de-la-economía-de-créditos-b8).

B8 agrega, **apagado por defecto** (`llm.credits.market.enabled`), un canal técnico candidato sobre
este mismo núcleo, sin segundo ledger ni migraciones: `MarketCreditChannelService`,
`JdbcMarketChannel` (lecturas por orden/cupo y cierre técnico monótono),
`VerifiedMarketPurchaseEvidence` y el puerto `MonetaryDebitVerificationPort`, sin adaptador de
producción (toda entrega falla cerrada). Contrato propuesto a Mercado y garantías verificadas en
[mercado-b8-creditos-ia-contrato-candidato.md](../contracts/equipos/mercado-b8-creditos-ia-contrato-candidato.md).

## Rendimiento del camino de inferencia

Medición reproducible: `CreditLedgerOverheadIT`, opt-in con `-Dllm.credit-overhead=true`. Corre el
ciclo real de cada llamada de IA por el adaptador (reservar, autorizar, registrar evidencia,
confirmar: cuatro transacciones con el timeout de 2 s), con 150 muestras tras 20 de calentamiento.
La base deshabilita solo los triggers `credit_*`.

| Escenario | p50 ms | p95 ms | máx ms |
|---|---:|---:|---:|
| Base, triggers `credit_*` deshabilitados | 195,6 | 230,0 | 316,0 |
| **No incorporada (todas las cohortes al desplegar)** | 194,0 | 218,6 | 295,3 |
| No incorporada, cohorte de 1.000 alumnos | 216,5 | 244,7 | 258,0 |
| TRACKING, 50 alumnos | 271,3 | 309,2 | 347,5 |
| TRACKING, 1.000 alumnos | 772,0 | 827,8 | 886,8 |
| MANAGED, 50 alumnos | 399,3 | 459,3 | 498,8 |
| MANAGED, 1.000 alumnos | 451,9 | 504,1 | 519,4 |

Windows, Docker Desktop, PostgreSQL 16 en Testcontainers. El IT usa `DriverManagerDataSource`
(una conexión física por sentencia), así que los absolutos están inflados frente a producción con
pool; lo comparable son las diferencias entre filas. La base usa el mismo Java nuevo: no mide el costo total respecto de develop ni aísla las consultas Java adicionales. Ningún ciclo falló ni se acercó al timeout.

- **Cohortes no incorporadas: sin sobrecosto medible de los triggers** (la diferencia está dentro del ruido). En
  Java se redujeron de cinco a tres las consultas extra por comando (`begin`, `prepare` y `flush`
  combinan la lectura del flag con la de la cohorte o la cola).
- **TRACKING crece con el tamaño de la cohorte** (+576 ms por ciclo con 1.000 alumnos, unos
  145 ms por comando): `credit_track_snapshot` recalcula la posición de todos los alumnos en cada
  escritura. MANAGED cuesta +200–260 ms por ciclo por la conciliación diferida.
- **Regla:** no incorporar ninguna cohorte (ni TRACKING ni MANAGED) sin repetir esta medición con
  su tamaño real, historia acumulada y el pool de producción, antes de la primera incorporación.
  Antes de incorporar cohortes grandes conviene acotar
  `credit_track_snapshot` al alumno afectado, en una migración nueva con aprobación.

La medición actual es un piso: la cohorte del IT comienza sin historia de llamadas y la base
contiene datos de prueba. Los postings append-only crecen con cada llamada y las conciliaciones
diferidas de V203 recalculan sobre esa historia. `credit_canonical_facts` agrega
`gateway_economic_entries` con `GROUP BY attempt_id` sin filtro por curso. Antes de habilitar la
primera cohorte se debe verificar con `EXPLAIN (ANALYZE, BUFFERS)` y volumen realista si el
planificador recorre toda esa tabla en cada conciliación, y repetir el benchmark con historia
acumulada. El escaneo global es una hipótesis pendiente de medición, no un resultado demostrado.
Esta condición de habilitación no bloquea el merge del incremento deshabilitado.

## Trazabilidad

Los writers legacy registran en el journal el `request_id` y el `traceparent` reales del pedido:
el PUT ADMIN y los comandos de financiación pasan el actor por `CourseBudgetPort.appendBudget`,
`NewAllocation` exige el actor y AUTO_INITIAL usa el iniciador autenticado. La única operación sin
request causal es la apertura interna de atribución. Registra un hijo de la traza del hilo, si la
hay, o una raíz W3C nueva y aleatoria, marcada `trace_origin: INTERNAL` en `credit_commands.result`.
Ya no se deriva ninguna traza fija del id de la fila.

## Respuesta a la revisión de la PR

| # | Observación | Resolución |
|---|---|---|
| 1 | Conflicto con develop y 4.39.0 duplicada | Mergeado `develop` (hasta `2b6ddd71`); las 4.39.0–4.42.0 de otros equipos quedan intactas y Créditos pasa a **4.43.0** con su entrada |
| 2 | Migraciones sin aprobación | Pendiente del dueño del servicio (ver abajo) |
| 3 | V203 (hoy V204) bloquea `student_ai_allocation` | `CHECK` `NOT VALID` + `VALIDATE` en V207; índice en V206 sin `CONCURRENTLY`, por incompatibilidad con el lock de Flyway |
| 4 | Costo en el camino de inferencia | Medido: sin sobrecosto de triggers en cohortes no incorporadas; costo de TRACKING/MANAGED cuantificado; regla de no incorporar sin medir; 5→3 consultas extra |
| 5 | Trazas fabricadas | Actor y correlación reales en el PUT legacy, en la financiación y en AUTO_INITIAL; raíz interna marcada solo sin request causal |
| 6 | Mercado sin llamador | Se mantiene a conciencia (decisión del usuario), documentado como sin integración productiva |
| 7 | Reglas dentro del adaptador | `CreditDrawdown` y `CreditFactDelta` en dominio con tests puros; test propio de `ProtectedAllocation` |
| 8 | Errores v2 que enmascaran fallos | Log con `request_id` en todos los mapeos; 500 para fallas no transitorias; duplicados concurrentes como 409 |
| 9 | Autorización v2 | Lectura de límites con `llm.funding-origin.read`; la carga sobre Users queda para acordar con Tema 01 |
| 10 | `NewAllocation` | Javadoc restaurado y actor obligatorio |
| — | Sugerencias | Journals y compromisos como campos; nombres de ids alineados; versiones `Long` obligatorias; este documento condensado |

## Requiere aprobación del dueño del servicio

1. Las migraciones V201–V207 (AGENTS.md §3.1), incluidos los locks de V204 y V206.
2. Mantener el esquema de Mercado (B7) congelado antes del contrato real.
3. Si se quiere `CREATE INDEX CONCURRENTLY` en V206: pasar Flyway a
   `postgresql.transactional.lock=false` en todos los entornos.
4. Antes del despliegue, confirmar en cada base persistente que `flyway_schema_history` no tiene
   versiones ≥ 201 y que nadie más tomó V201–V207.
5. Incorporar cualquier cohorte, solo tras medir su tamaño real, historia acumulada y pool
   productivo, incluido el análisis del plan de conciliación indicado arriba.
6. La carga de consultas de permisos frescos a Users (con Tema 01) antes de habilitar rutas v2.

## Evidencia (histórico)

Esta sección registra gates anteriores. La evidencia vigente del código de `b4aaec49e` está en
[Correcciones de revisión de PR #379](#correcciones-de-revisión-de-pr-379).

Gate integral sobre el merge `af1c303ad` (migraciones V201–V207, sincronizado con `develop`
`2b6ddd71`), ejecutado de forma secuencial con el exit code de cada paso:

| Gate | Resultado |
|---|---|
| `git diff --check` | exit 0 |
| `./mvnw clean compile` | exit 0 |
| `./mvnw verify -Dintegration=true` | exit 0, BUILD SUCCESS, 41:09 min |
| `./mvnw jacoco:report` | exit 0 |

- Surefire `llm-service`: 9.792 tests, 0 fallos, 0 errores, 10 skips. Failsafe: 1.946 tests, 0 fallos,
  0 errores, 3 skips (2 de `RagQualityCalibrationIT` por el modelo ONNX local y el opt-in
  `CreditLedgerOverheadIT`). Providers, `lab-fake-gateway` y fixtures: todos en verde.
- Antes de esta corrida pasó otro gate integral completo sobre el código de `d468194a1` con la V200
  previa (9.663 + 1.938 tests, mismo resultado). `develop` tomó luego la V200: se renumeró y se
  repitió el gate.
- Incluye `CreditProvenanceIT` 65, `EconomicLedgerIT` 74, `CourseBudgetControllerIT` 41,
  `GatewayEconomicUpgradeIT` 12, `AllocationReplayIsolationIT` 6 y los tests de dominio nuevos
  (`CreditDrawdownTest` 5, `CreditFactDeltaTest` 10, `ProtectedAllocationTest` 7).
- Checkstyle 0 violaciones (10 módulos), PMD sin fallos, snake-guard 0 y `jacoco:check` aprobado.
  JaCoCo: bundle **96,24 %**, `domain` 92,11 %, `domain.rag` 98,39 %,
  `domain.ai.economy.credits` 98,98 %. Umbrales y exclusiones sin cambios.

Intentos que fallaron antes del verde, sin cambios de código entre ellos y el reintento:

- Una corrida focalizada se colgó en la migración del índice (entonces V205, hoy V206) al probar `CREATE INDEX CONCURRENTLY` (ver migraciones);
  por eso quedó sin `CONCURRENTLY`.
- Dos rondas focalizadas fallaron por PMD (`CommentSize`, complejidad de `CreditRecording.post`,
  una variable sin uso) y se corrigieron en código, sin tocar reglas.
- El primer gate integral falló con 2 errores en `OutboundUrlGuardTest` y `OutboundAllowlistTest`
  (RAG, idénticos a `develop`): resuelven DNS real de `www.utn.edu.ar` y la resolución falló en ese
  momento (`UnknownHostException`). Al minuto el DNS resolvía y el reintento pasó.
- En rondas anteriores (ver historial), `JdbcVerificationRepositoryIT` falló de forma intermitente
  por la carrera de `CalibrationVerificationWorker` en el contexto de los IT. Es ajena a esta rama y
  conviene corregirla en otra PR.

`verify.yml` solo corre en PRs hacia `main`: una PR hacia `develop` no ejecuta este gate en CI.

## Cómo validar

```bash
git diff --check
./mvnw clean compile
./mvnw verify -Dintegration=true
./mvnw jacoco:report
./mvnw -pl app -am test-compile failsafe:integration-test -Dit.test=CreditLedgerOverheadIT -Dllm.credit-overhead=true -Dfailsafe.failIfNoSpecifiedTests=false
```

## Correcciones de revisión de PR #379

- OpenAPI principal: rutas `/v2/credits/**` relativas al servidor `/api/llm`;
  documento independiente con rutas completas y seguridad humana explícita por operación.
- TRACKING: presupuesto y asignaciones pasan actor, request ID y traceparent al trigger
  mediante contexto local a la transacción. La regresión comprueba ambos writers y ausencia
  de contaminación de contexto entre transacciones.
- Benchmark: las cifras aíslan triggers; no comparan el costo Java total con develop.
- V202 se corrigió antes del despliegue, bajo el inventario documentado de uso exclusivo en
  Testcontainers. Si una base persistente ya la aplicó, requiere una migración posterior;
  no usar `repair` para ocultar cambios de checksum.

Validación vigente del código de `b4aaec49e` (2026-11-01): `git diff --check`, `mvnw clean compile`,
`mvnw verify -Dintegration=true` y `mvnw jacoco:report`, todos exit 0. Gate final: BUILD SUCCESS,
01:07 h; 9.793 unitarias de app (10 skips) y 1.947 integraciones (3 skips), sin fallos ni errores.
Checkstyle 0 violaciones, PMD aprobado, JaCoCo 96,24 % de instrucciones y 95,96 % de líneas.
Focalizadas: `CreditEconomyContractTest` y `CreditProvenanceIT` (66 escenarios), aprobadas.
El primer gate pasó todas las pruebas pero falló PMD por orden de declaraciones del método nuevo;
se corrigió en código, se verificó PMD y se repitió el gate integral sin cambiar reglas.
El gate se ejecutó sobre el árbol final antes de crear ese commit; luego se añadió el resumen
documental. Los ajustes editoriales posteriores no modifican Java, SQL, tests ni contratos.
