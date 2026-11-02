# Economía de Créditos por partidas — historial de implementación y evidencia

> **Historial, no estado vigente.** Registro cronológico de las rondas B0–B9, con sus intentos
> fallidos, correcciones y logs, tal como se ejecutaron (numeración original V199–V203 y
> OpenAPI 4.36.0). El estado vigente, las migraciones V200–V206 y la respuesta a la revisión de
> la PR están en [economia-creditos-por-partidas.md](economia-creditos-por-partidas.md).

Base: `012ae25c21278385f266e10d261b59fa5e18c6e4`. El plan funcional fue aprobado
por el usuario. Este archivo distingue esa aprobación de la implementación efectiva.

Los logs, manifests y checkpoints que se citan por nombre (`credit-*.log`, `credit-b9-*`,
`checkpoints/...`) quedaron fuera del repositorio, en el entorno local de quien ejecutó cada
ronda; no se versionan. `verify.yml` no corre en PRs hacia `develop`: para revisar, la evidencia
es el gate local integral, que debe repetirse sobre la rama sincronizada.

> **Renumeración del 2026-11-01.** `develop` incorporó `V199__backfill_rag_rows_organization.sql`.
> Con autorización del usuario, las migraciones de esta rama pasaron a **V200–V204** (`git mv`,
> mismo contenido): V199→V200 provenance, V200→V201 legacy tracking, V201→V202 atribución
> canónica, V202→V203 respaldo y actores, V203→V204 derechos protegidos. Las secciones
> históricas de abajo conservan la numeración con la que se ejecutaron (V199–V203).

## Decisiones aprobadas

- USD conserva la autoridad; CREDITS_V1 representa 100.000 Créditos/USD.
- Una bolsa por cohorte con financiación ADMIN y docente identificada.
- El nuevo comando ADMIN fija su contribución, no el agregado.
- El PUT ADMIN legacy conserva su semántica. Cuando pueda sobrescribir aportes
  independientes debe responder 409 `economic_contract_upgrade_required`, mediante
  ProblemDetail y sin escrituras parciales.
- MANAGED y aprobación docente requieren evidencia de transición frontend y el nuevo
  comando ADMIN disponible y probado. No hay transición transparente automática.
- El respaldo docente es autorización interna, no fondos bloqueados en un proveedor.
- Las keys personales e inferencias institucionales conservan su tratamiento actual.
- FIFO conserva antigüedad económica y secuencias durables; las restricciones de
  respaldo y los derechos comprados son dimensiones distintas.
- Congelar no borra asignaciones, consumos, reservas expuestas ni historia.
- Mercado transfiere capacidad previamente comprometida; no crea financiación.
- Las compras pueden cubrir deuda previa, incluso si queda deuda residual.

## Aplicación de una compra

Para un snapshot transaccional A (asignación), C (consumo), R (reservas) y Q (compra):

```text
Dc = max(C - A, 0)
Dt = max(C + R - A, 0)
Qc = min(Q, Dc)
Qr = min(Q - Qc, Dt - Dc)
Qf = Q - Qc - Qr
A' = A + Q
available' = A' - C - R
```

Corrección funcional adicional aprobada durante la implementación: con congelaciones
y evidencia tardía, Qc/Qr se determinan por obligaciones realmente descubiertas en las
partidas, no solo por `max(C-A,0)`. `PurchaseApplication.byObligations` conserva A+C/R
canónicos y el disponible firmado, pero recibe consumo y reservas sin derechos utilizables
que los respalden. Ejemplo aprobado: A=15.000 (5.000 activos consumidos y 10.000 comprados
congelados), C=8.000, compra 5.000: cubre 3.000, protege 2.000 nuevos, mantiene los 10.000
congelados y disponible contable final 12.000. La fórmula agregada sigue siendo válida
para la situación simple sin restricciones ni desajustes de atribución.

Qc cubre consumo anterior: no es otro débito ni derecho pendiente. Qr respalda
reservas anteriores: no es consumo ni capacidad libre. Al liberar la reserva,
la parte adquirida no consumida recupera protección libre. Qf es remanente libre
comprado protegido. La cobertura debe referenciar obligaciones existentes, sin
reescribir sus hechos históricos ni liberar dos veces el exceso de curso.

El piso absoluto es C + R + comprado protegido libre. El comprado reservado ya
está incluido en R. Una reducción requiere además lotes gratuitos materializables.

Ejemplos USD: A=.10, C=.12, R=0, Q=.05 produce A'=.15, disponible=.03 y derecho
pendiente=.03. Si C=.17, disponible=-.02 y derecho pendiente=0. La compra no se
rechaza por esa deuda residual.

## Estado de implementación

El estado efectivo se detalla por bloque abajo. **B5/B7 quedan cerrados para el
alcance interno con validación focalizada**; siguen pendientes la revisión final
B0–B7 y el gate integral B9. No se acredita habilitación ni integración comercial.

Reglas puras reutilizadas:

- `PurchaseApplication`: desglose exacto de compra y cobertura.
- `ProtectedAllocation`: piso y límite materializable de reducción.
- `CreditLotAllocator`: selección FIFO determinista, sin mutaciones ni locks propios.

Persistencia nueva (solo ejecutada en PostgreSQL efímero de tests):

- V199 crea las ocho estructuras aprobadas, índices y claves compuestas de tenant.
  Checkpoint, journal y comandos terminados son inmutables. Los postings solo pueden
  añadirse al comando en su misma transacción; no pueden agregarse después del commit.
- V200 incorpora explícitamente una cohorte verificada como TRACKING, preservando
  snapshot/fingerprint de las filas originales. El replay no duplica aperturas.
  No se ejecuta una incorporación automática al migrar ni desde GET.
- Triggers mantienen posiciones consolidadas `LEGACY_UNKNOWN` para presupuesto,
  asignaciones y hechos del ledger, en la misma transacción del writer. Esto cubre
  las rutas persistentes compartidas por USD, Créditos, bulk y AUTO_INITIAL.
  **No equivale a atribución FIFO de reservas/consumo entre fuentes.**
- Con fuentes independientes aprobadas, los writers sin procedencia conciliable
  fallan. Los comandos nuevos escriben journal antes de la proyección canónica y
  validan conciliación al finalizar la transacción. No se inventa origen legacy
  para resolver una divergencia. Los cambios sin delta financiero no se bloquean.
- `CreditProvenancePort` / `JdbcCreditProvenanceAdapter`: corte explícito y lecturas
  en una consulta, acotadas por organización y cohorte, sin detalles de credenciales.

Financiación interna implementada y conectada a la vertical HTTP B4/B6, deshabilitada por defecto:

- `FundingRequestPort` / `JdbcFundingRequests`: límites configurables versionados,
  solicitudes pendientes, cancelación, idempotencia y auditoría durable. Revalida
  dueño, revisión y estado de key; un grupo compartido debe estar asociado privadamente
  a la credencial. No se puede omitir o falsificar su grupo para eludir cuota.
- `FundingApprovalPort` / `JdbcFundingApprovals`: aprobación exacta o rechazo con
  actor económico independiente del dueño de la key. La aprobación revalida respaldo
  técnico y políticas, crea fuente/partida y aumenta presupuesto canónico una sola vez.
  No reserva ni verifica fondos comerciales del proveedor.
- `FundingAdministrationPort` / `JdbcFundingAdministration`: contribución institucional
  absoluta; conserva aporte docente. Aumentos crean partidas ADMIN nuevas y retiros
  usan partidas institucionales libres en FIFO inverso. Protege compromisos actuales
  y confirma journal y presupuesto conjuntamente.
- Estos puertos **no son fronteras de autorización pública**. Los casos de uso,
  controladores, DTO y evaluación fresca de permisos de B4/B6 se detallan más abajo;
  la existencia del código no acredita grants externos ni autoriza su activación.

Compatibilidad pública parcial:

- El PUT ADMIN conserva legacy y repeticiones sin otra versión. Si MANAGED contiene
  aportes docentes aprobados, un cambio de total produce ProblemDetail 409
  `economic_contract_upgrade_required` con correlación, antes de escribir.
- OpenAPI propio actualizado a 4.36.0 para documentar ese conflicto. AsyncAPI y
  contratos de otros equipos permanecen intactos.
- El recorrido legacy MANAGED sin aportes independientes utiliza el bridge de
  presupuesto y el journal de asignaciones. La integración y sus pruebas de cierre
  se detallan en la sección B2/B3; no implica una transición frontend transparente.

Pendientes concretos:

| Bloque | Estado efectivo / trabajo restante |
|---|---|
| B0 | ADR-031 e invariantes escritos; contrato HTTP propio v2 publicado en la vertical B4/B6 |
| B1 | Esquema, journal, corte, proyecciones y comandos internos reales; seguir validando restricciones y rendimiento |
| B2 | Completo para los writers actuales: USD/Créditos, individual/bulk, AUTO_INITIAL, financiación independiente, retiros y compras; validación PostgreSQL/HTTP y compatibilidad legacy/TRACKING aprobadas |
| B3 | Completo para el ciclo canónico: apertura, FIXED, REQUEST→ATTEMPT, deltas, exposición, restitución, cobertura y recuperación; validación focalizada aprobada, gate integral B9 pendiente |
| B4 | Completo para la vertical HTTP interna: contribuciones, solicitudes, decisiones, cancelación, límites y autorización fresca; habilitación externa pendiente |
| B5 | Completo para el alcance interno: protección, congelación selectiva, revisión de key, reactivación y sustitución; PostgreSQL, exposición, ajustes y concurrencia focalizada aprobados |
| B6 | Completo para la vertical HTTP interna: lecturas por audiencia, DTO, OpenAPI, permisos, privacidad y pruebas; pantallas/activación externas pendientes |
| B7 | Completo para el alcance financiero interno: cupos, órdenes, cierre parcial/definitivo, incertidumbre, terminalidad e idempotencia; pruebas PostgreSQL y concurrencia aprobadas. B8 comercial continúa separado |
| B9 | Gate integral aprobado sobre el árbol final el 2026-11-01 (ver sección B9); la segunda ronda falló en `GatewayEconomicUpgradeIT` antes de corregirse. No acredita B8 ni habilitación |

No se habilita MANAGED ni ninguna fuente docente en entornos persistentes. Los tests
usan fixtures de transición aprobada para ejercitar los comandos internos. Las
pruebas de derechos comerciales usan un fake; no hay integración externa operativa. No se tocaron flags,
AGENTS.md, CLAUDE.md, migraciones históricas ni configuraciones de calidad.

### Atribución canónica conectada

V201 introduce una vista de hechos canónicos (`OPENING`, `FIXED`, `REQUEST`, `ATTEMPT`),
una cola transitoria de referencias en configuración local de la transacción PostgreSQL,
y validación diferida obligatoria. No es otra tabla/cola durable ni un contrato externo.
El adaptador procesa las referencias antes de confirmar; la validación rechaza
un writer que deje el ledger y la procedencia diferentes. El marcador local por sí solo
no autoriza un commit. El procesador Java está conectado; las pruebas de cierre de
reserva expuesta, ajuste y congelación entre fuentes se registran en la sección B2/B3.

El journal ahora permite fragmentos múltiples del mismo tipo por comando y enlaza
`related_posting_id` dentro de la misma cohorte. El replay se protege a nivel de comando;
el PK identifica cada fragmento. Las partidas conservan secuencias originales de financiación
y asignación al sustituir respaldo en la misma ubicación; una adquisición/asignación en
otra ubicación conserva financiación y recibe su secuencia de ubicación nueva.

Reglas técnicas de atribución y restitución:

- Un posting positivo de reserva/consumo es un segmento durable; las restituciones
  negativas referencian ese segmento y nunca una partida ajena.
- Las coberturas usan pares que suman cero: `CONSUMPTION_COVERAGE` o
  `RESERVATION_COVERAGE` positivo en la partida que aporta respaldo y negativo en
  la partida original, referenciando el segmento original. El débito/reserva canónico
  conserva su ubicación histórica. Uso efectivo por partida = canónico + cobertura.
- Consumir o liberar una reserva cubierta revierte su par de cobertura, disminuye
  la reserva canónica original y consume (solo si corresponde) la partida que la
  respaldaba. Restituir un consumo cubierto devuelve protección a la compra pertinente.
- Request→attempt conserva fragmentos y su orden. Retención expuesta puede liquidarse
  aunque su fuente se haya congelado; una autorización nueva no puede despachar con
  fragmentos congelados.
- FREE/recarga con deuda puede reclasificar capacidad que ya respaldaba esa obligación,
  sin requerir dos veces capacidad libre. Si usa otro origen, la cobertura libera el
  compromiso anterior una sola vez. Una compra siempre transfiere sus fuentes desde
  el cupo: nunca reutiliza ese crédito como nueva financiación.
- La cobertura comprada usa obligaciones reales de las partidas. El usuario aprobó
  cubrir consumo devengado sin respaldo aun cuando `C-A` agregado no sea negativo
  por Créditos congelados. La compra incrementa `A` completo; solo el remanente
  no consumido conserva protección.
- Validar remanentes globales firmados: no ocultar déficits de un origen truncándolos
  a cero y sumando luego capacidad de los demás. Los saldos utilizables deben descontar
  obligaciones sin respaldo sin acuñar financiación para cuadrarlas.

Verificación incremental ejecutada: 58 casos `EconomicLedgerIT` pasan con
TRACKING activo; 24 casos `CreditProvenanceIT` pasan en PostgreSQL real (V199–V202),
incluida compra menor que la deuda, protección, congelación, sustitución y lecturas.
`CreditProvenanceIT` cubre además replay, tenant, rollback,
reservas/confirmación, límites concurrentes, grupo compartido, auditoría fallida,
aprobación, ADMIN independiente y retiro materializable. Los números exactos del
último árbol deben tomarse del último log, no de una ejecución anterior.

### Validación incremental del 2026-10-31, cierre de calidad

- `credit-close-current.log` fuera del repositorio: BUILD SUCCESS. Ejecutó
  `test-compile failsafe:integration-test failsafe:verify checkstyle:check pmd:check`
  con CreditProvenanceIT (26), EconomicLedgerIT (58) y AllocationReplayIsolationIT (6).
  Total: 90 pruebas de integración, sin fallos; PostgreSQL efímero con V199–V202.
- Checkstyle y PMD pasan en esa ejecución. No se cambiaron reglas ni exclusiones.
- `git diff --check` pasa. No se ejecutó el lifecycle integral `verify`, ni
  `clean compile` ni el reporte final de JaCoCo; no se acredita cobertura final.
- Se separaron las fases de atribución y restitución, sin modificar hechos canónicos.
- La recarga limita la reutilización de respaldo al exceso agregado por alumno y
  fuente: un déficit local no permite asignar otra vez capital ya comprometido.
- La clave de transporte comercial se registra en credit_commands, con caller
  técnico real, fingerprint de términos y resultado durable en la misma transacción.
  Reutilizarla con otra orden revierte la operación; replay no duplica entregas.

B0–B7 no están cerrados integralmente: la vertical B4/B6 se completó posteriormente
como se detalla abajo; siguen pendientes el cierre de ofertas, escenarios de otros
bloques y el gate integral. La validación focalizada no acredita readiness del backend completo.

## Cierre de la vertical HTTP B4/B6 — 2026-10-31

Estado: B4 y B6 conectados y validados dentro de LLM, con capacidades públicas
apagadas. No se modificaron contratos de Identity, Courses, Gateway, Mercado o
Accounting ni se agregaron migraciones en esta vertical. V199–V202 se aplicaron
en PostgreSQL efímero durante las pruebas.

Contratos propios: [OpenAPI HTTP](../contracts/credit-economy.openapi.json),
referenciado desde `llm-service.openapi.yaml`, y
[autorización y dependencias](../contracts/credit-economy-authorization.md).

Prefijo: `/api/llm/v2/credits/courses/{course}`.

| Método | Sufijo | Operación |
|---|---|---|
| POST | `/funding/admin-contribution` | Contribución institucional absoluta independiente |
| POST | `/funding/requests` | Solicitud docente con credencial propia |
| POST | `/funding/decisions` | Aprobar o rechazar, con versiones de fuente/cohorte |
| POST | `/funding/cancellations` | Cancelación de solicitud propia pendiente |
| POST | `/funding/limits` | Configurar límites y versión de política |
| POST | `/funding/backing` | Congelar, pasar a revisión o reactivar con respaldo aprobado |
| POST | `/funding/substitutions` | Sustituir respaldo docente por ADMIN sin nueva asignación |
| GET | `/economy` | Capacidad de cohorte para docente autorizado por Courses |
| GET | `/funding/economy` | Economía agregada institucional y componentes independientes |
| GET | `/funding/sources` | Fuentes y estados para autoridad económica |
| GET | `/funding/requests/me` | Solo fuentes docentes del actor autenticado |
| GET | `/funding/limits` | Límites, utilización, restante y versiones |
| GET | `/students/{student}` | Posición y límites seguros de reducción para docente autorizado |
| GET | `/me` | Saldo propio contable/utilizable, reservas, protección y congelación |
| GET | `/me/history` | Últimos cien movimientos públicos propios (un posting por fila), con `domain` desde la 0.2.0 |

`CreditFundingService` conecta los comandos con los puertos transaccionales
existentes. `CreditEconomyAuthorization` exige modo ON, persona real, coherencia
entre identidad autenticada/cabeceras, organización verificada, permiso general y
capacidad específica frescos, además de Courses cuando corresponde. Consulta el
PermissionSource oficial una vez por operación y utiliza el starter con una caché
efímera de ese snapshot: no reutiliza grants entre peticiones ni modifica la caché
global. Esto es necesario porque `sensitive=true` en el starter instalado evita
stale fallback, pero no evita su TTL ordinario. Falla de dependencia responde 503;
revocación o falta de permiso responde 403, sin escrituras financieras.

El usuario, organización, revisión de key y grupo económico no se aceptan como
afirmaciones del cliente. El servicio verifica ownership y el adaptador lo revalida
bajo lock. Se corrigió la resolución de grupo verificado en `requestOwned` y el
replay conserva la revisión/grupo originales del comando, incluso tras rotación.
Una congelación no puede incluir una credencial de reemplazo: ese cambio requiere
el flujo de reactivación que vuelve a verificar ownership/revisión.

Se requieren `X-Request-Id` y `traceparent` en las operaciones nuevas, más
`Idempotency-Key` para comandos. Los
DTO de lectura mantienen separados saldo contable, utilizable, reservado, comprado,
protegido, congelado y reducción materializable; los importes son strings CREDITS_V1.
No exponen secretos, fingerprints, referencias Vault ni evidencia privada.

Compatibilidad: no se reinterpretó el PUT ADMIN ni los DTO anteriores. El conflicto
legacy sigue siendo `409 economic_contract_upgrade_required`. No existe endpoint
para activar MANAGED. Los adaptadores requieren el checkpoint y la transición
frontend aprobada antes de habilitar operaciones gestionadas.

### Evidencia sobre el árbol de cierre

- Log externo al repo: `credit-http-complete.log`, BUILD SUCCESS.
- Comando: `mvnw -pl app -am test failsafe:integration-test failsafe:verify checkstyle:check pmd:check`
  con selección focalizada de ocho clases unitarias/HTTP/contrato y `CreditProvenanceIT`.
- 43 pruebas unitarias/HTTP/contrato y 27 de PostgreSQL: 70 aprobadas, sin fallos.
- El escenario HTTP/PostgreSQL se volvió a ejecutar focalizadamente tras añadir
  el intento de solicitar financiación con credencial de otro profesor: 1 prueba
  aprobada, 404 sin fuentes nuevas. Log: `credit-http-ownership.log`.
- Incluye revocación sin invalidar manualmente cachés, permiso general revocado,
  falta de permisos/configuración, M2M rechazado, autoridad de Courses, ownership,
  tenant ajeno, privacidad, headers de traza, contrato DTO y rollout apagado.
- El escenario HTTP con PostgreSQL ejercita todos los comandos y GET nuevos,
  contribución ADMIN junto a docente, replay y versiones, límites, congelación,
  reactivación, sustitución, replay tras rotación y fallo después de escribir la
  proyección: se comprueba rollback de financiación y journal. Los GET no crean
  comandos, inicializaciones ni financiación.
- Se reutilizaron las regresiones de permisos del repositorio y las 14 de
  CourseBudgetService, más el error legacy correlacionado.
- Checkstyle y PMD aprobados sin modificar reglas, exclusiones ni umbrales.
- No se ejecutaron `clean compile`, el lifecycle integral `verify` ni JaCoCo final
  en esta vertical. No se acredita cobertura integral ni readiness de los demás bloques.

### Habilitación todavía pendiente

`llm.credits.http-enabled` permanece ausente/apagado por defecto. Los códigos nuevos
indicados en el documento de autorización requieren alta/grants reales de Identity.
No se simulan permisos disponibles en producción. Deben coordinarse la transición
frontend por cohorte, las políticas económicas explícitas y el rollout autorizado.
Los principales M2M siguen rechazados; sus scopes/audiencias y el protocolo comercial
son B8 y requieren acuerdos externos. Las pantallas nuevas no están implementadas.

Todo el trabajo continúa sin commit en `feature/g03-credit-economy`; no hubo push,
PR, cambios de flags productivos, operación sobre bases persistentes ni despliegue.

## Cierre financiero B2/B3 — 2026-10-31

Alcance: writers y atribución canónica. No se modificó la autorización B4/B6 ni se
habilitaron rutas, MANAGED o enforcement en entornos reales.

| Writer / hecho | Integración financiera ejercitada |
|---|---|
| PUT ADMIN legacy | `CourseBudgetService` → `CourseBudgetRepository` → `CreditLegacyBudgetJournal`; los aumentos posteriores al corte son ADMIN conocidos, la apertura continúa LEGACY_UNKNOWN |
| Contribución ADMIN y aprobación docente | Puertos transaccionales existentes; presupuesto, financiación y journal atómicos; pruebas HTTP/PostgreSQL B4/B6 conservadas |
| Asignación absoluta USD/Créditos, individual/bulk | `CourseBudgetService` y `CreditAllocationJournal`; piso C+R+comprado libre, reducción materializable y cobertura de obligaciones reales |
| Recarga USD/Créditos, individual/bulk | `IndividualBudgetCredits` y `BulkCreditTopUps`; replay durable, auditoría y procedencia en la misma transacción |
| AUTO_INITIAL | Reutiliza el journal de asignación; PENDING_POOL si no hay capacidad utilizable, sin gastar cupos Mercado ni capacidad congelada |
| OPENING / corte anterior | Conserva identidad histórica y procedencia desconocida; migración explícita y conciliada, nunca desde GET |
| FIXED | Reserva, exposición, confirmación única, liberación y recuperación en `JdbcEconomicLedgerAdapter` + `CreditLedgerJournal` |
| PROVIDER_COST | REQUEST → ATTEMPT, reservas parciales, liquidación por delta, evidencia tardía, ajustes y recuperación sobre el mismo ledger |
| Compra interna | Cupo → asignación adquirida → cobertura C/R; sin nuevo FUNDING ni otro débito; deuda residual permitida |
| Retiro/reducción | Solo capacidad libre materializable; cupos, obligaciones y derechos adquiridos se incluyen en los controles |

Correcciones de esta vertical:

- Una reserva histórica no autoriza consumir saldo congelado adicional. La
  liquidación usa los segmentos todavía retenidos; el exceso usa fuentes activas
  o conserva un déficit trazable.
- `CreditCommitments` conecta los controles anteriores con los compromisos por
  fuente. Un cupo se cuenta por su asignación; sus órdenes reservadas no vuelven a
  descontarlo. Las recargas pueden formalizar una obligación ya respaldada sin
  requerir otra vez la misma capacidad libre.
- La cobertura limita el importe al exceso real del alumno/fuente. Excluye del
  cálculo la partida que se acaba de adquirir: incluirla antes de enlazar la
  cobertura ocultaba la deuda cuando ambas partidas tenían la misma fuente.
- Los déficits negativos de fragmentos reducen el disponible utilizable; no se
  truncaron antes de sumar las partidas positivas.
- Los retiros institucionales consultan `credit_source_positions`, incluyendo
  cobertura y derechos, y comprueban capacidad global antes de retirar por fuente.
  El bridge legacy aplica la misma guarda. Se reprodujo un retiro indebido de
  .15 USD cuando solo había .10 libres: la consulta cruda omitía una obligación
  junto a un derecho comprado restituido. La regresión exige rechazo y rollback
  completo del retiro excesivo y permite retirar exactamente .10.
- `CoursePoolSnapshot` conserva `availableUsd` contable y agrega únicamente un
  dato interno `distributableUsd`. El DTO HTTP conserva sus campos: `available`
  sigue contable y `distributable_credits` refleja el máximo utilizable. El replay
  anterior sin el dato nuevo mantiene su valor histórico mediante constructor
  compatible y fallback de deserialización.
- V203 reemplaza solamente `credit_source_positions`. No cambia filas, partidas,
  financiación o consumo histórico. La exposición por alumno/fuente considera:

  ```text
  exceso comprometido = max(C_efectivo + R_efectivo + comprado_libre_protegido − A, 0)
  exceso de consumo   = max(C_efectivo + comprado_libre_protegido − A, 0)
  ```

  El comprado reservado ya está en R. Esto evita que un derecho restituido por un
  ajuste negativo respalde simultáneamente otra obligación. El derecho vuelve a
  estar protegido, incluso congelado, y la otra obligación sigue comprometida.
  Una compra posterior puede cubrirla sin crear otro consumo ni proteger otra vez
  la parte que absorbió esa obligación.

Las pruebas nuevas reutilizan dieciséis escenarios canónicos existentes en MANAGED,
además de conservar sus variantes TRACKING. Incluyen conexiones independientes,
barreras de inicio para congelación/reserva, confirmación y liberación concurrentes,
recuperación tras reinicio o commit incierto, fallo real inyectado después de escribir
un posting, reserva cubierta por compra, liberación y liquidación parcial, restitución
de protección, operaciones expuestas anteriores al corte y los endpoints anteriores.
Un ajuste positivo con todo el respaldo asignado conserva un déficit de -.05 USD;
agregar una fuente de .10 deja solo .05 distribuibles, no .10. Se comprueba el
rechazo de una recarga por .06 y la aceptación de .05 sin financiar ficticiamente
la deuda ni truncar el déficit anterior.
Las verificaciones `credit_positions_match` y `credit_facts_match` contrastan el
journal con proyecciones y hechos canónicos por referencia, no con costos físicos.

### Evidencia final sobre el árbol de cierre

Log: `credit-b23-complete.log`, BUILD SUCCESS,
2026-10-31 22:04:10 -03:00. Comando efectivamente ejecutado:

```text
mvnw.cmd -pl app -am test failsafe:integration-test failsafe:verify checkstyle:check pmd:check
  -Dtest=CourseBudgetServiceTest,BulkCreditTopUpsTest
  -Dsurefire.failIfNoSpecifiedTests=false
  -Dit.test=EconomicLedgerIT,CreditProvenanceIT,AllocationReplayIsolationIT,CourseBudgetControllerIT
  -Dfailsafe.failIfNoSpecifiedTests=false
```

| Selección | Aprobadas | Fallos / errores / omitidas |
|---|---:|---|
| CourseBudgetServiceTest | 14 | 0 / 0 / 0 |
| BulkCreditTopUpsTest | 2 | 0 / 0 / 0 |
| CreditProvenanceIT | 42 | 0 / 0 / 0 |
| EconomicLedgerIT | 74 | 0 / 0 / 0 |
| CourseBudgetControllerIT | 41 | 0 / 0 / 0 |
| AllocationReplayIsolationIT | 6 | 0 / 0 / 0 |
| Total | 179 | 0 / 0 / 0 |

163 pruebas de integración y 16 unitarias; Testcontainers ejecutó PostgreSQL real
y las dependencias efímeras del contexto HTTP existente. Checkstyle: cero
violaciones. PMD: aprobado. Las reglas, exclusiones y umbrales permanecen intactos.
Los fallos reproducidos antes de corregirlos constan en los logs externos
`credit-b23-managed-repro.log`, `credit-b23-refund-repro.log` y
`credit-b23-withdraw-repro.log`. No se eliminaron pruebas ni aserciones previas.

Se añadieron quince escenarios a CreditProvenanceIT y dieciséis variantes
MANAGED que reutilizan escenarios existentes de EconomicLedgerIT. El nuevo test
de snapshot comprueba capacidad restringida y replay anterior sin el campo
interno nuevo. La ronda final incluye nuevamente todos esos casos, las rutas HTTP
legacy y el aislamiento de replays después de la corrección del retiro ADMIN.

`git diff --check` aprobado. La compilación principal y de tests se ejecutó en la
ronda focalizada. No se ejecutaron `clean compile`, el lifecycle integral `verify`
ni el reporte final JaCoCo en este cierre: siguen reservados para B9. El goal
`failsafe:verify` informado valida solamente las integraciones seleccionadas;
no se presenta como el gate integral ni acredita cobertura final del 90%/RAG.

B2/B3 quedan cerrados para el alcance interno actual; no quedan writers o casos
críticos de recuperación conocidos pendientes en estos bloques. En aquel cierre,
B5/B7 conservaban los pendientes resueltos en la sección siguiente. B8 requiere acuerdos externos y B9 el
gate integral. No se declara el backend completo listo para integración o activación.

El fetch autorizado actualizó `origin/develop` a
`dd5604cbcb3b36a3c9a276f2e5971c6d24c2c9ae`; no apareció una migración remota V199 o
posterior. No se integraron cambios remotos ni se cambió la rama/base del worktree.
V199–V202 se preservaron; V203 es aditiva y se aplicó únicamente sobre PostgreSQL
efímero de Testcontainers, junto a las 169 migraciones válidas hasta esa versión.
No se operaron bases persistentes ni se habilitó MANAGED o ningún flujo real.
El trabajo se conserva sin commits, push, PR, despliegues ni cambios a
AGENTS.md/CLAUDE.md. La aprobación/rollout de migraciones, permisos externos,
transición frontend y protocolo comercial continúan siendo condiciones de activación.

## B5/B7 — Cierre interno de respaldo y Mercado (validado focalmente)

### Preservación antes de implementar

Checkpoint inicial fuera del repositorio:
`checkpoints/credit-economy-b57-20261031-230548`.
Incluye los 77 archivos tracked modificados y untracked presentes al comenzar,
con copia byte a byte, hashes SHA256 verificados y `manifest.json` con rama,
HEAD y rutas relativas. No se usó stash ni se creó un commit. No contiene `.git`,
logs, entornos, builds ni credenciales operativas; el escaneo de formatos conocidos
de secretos no produjo coincidencias. Las referencias sintéticas de tests no son keys.

Recuperación: consultar `RECOVERY.txt`, crear otro checkout del HEAD indicado en el
manifest (`012ae25c21278385f266e10d261b59fa5e18c6e4`), verificar los hashes y copiar
`files/` preservando rutas relativas. No copiar a ciegas sobre un worktree modificado.
El checkout principal no se modificó.

### Funcionalidad implementada

- La congelación continúa siendo selectiva por fuente, sin cambiar financiación,
  asignaciones o derechos. Las reservas expuestas pueden liquidarse con evidencia;
  no se admiten nuevos consumos sobre fragmentos congelados.
- Una sustitución total sin financiación docente residual deja la fuente en
  `RETIRED`: no puede reactivarse el aporte sustituido. Una sustitución parcial
  conserva únicamente su financiación residual. El nuevo respaldo ADMIN no vuelve
  a acreditar al alumno ni cambia el agregado de presupuesto.
- Las copias de partidas y la nueva raíz ADMIN conservan parent, antigüedad y
  secuencias FIFO originales. El movimiento de reservas de órdenes sigue un orden
  durable de postings, no el orden accidental de un GROUP BY.
- Rotar una key activa provoca `REVIEW_REQUIRED`; reactivarla exige revisión y
  evidencia económicas nuevas. Replay de una aprobación anterior no anula una
  rotación posterior. Reemplazar por otra credencial verifica propietario y grupo;
  la key anterior deja de afectar al aporte y no se crea financiación adicional.
- `MarketCapacityPort` incorpora cierre, observación de incertidumbre y consulta
  de estados internos. No se agregaron endpoints M2M, scopes, topics, pagos ni
  adaptadores comerciales productivos.
- Repetir la observación de incertidumbre con la misma clave después de resolver
  una orden devuelve su identidad sin degradar DELIVERED/CANCELLED. Una transición
  nueva incompatible sigue fallando; cambiar términos conserva el conflicto.

### Cupos y órdenes

| Estado / operación | Garantía local |
|---|---|
| OPEN | Solo admite órdenes nuevas con capacidad utilizable |
| Solicitud de cierre | OPEN→CLOSING; detiene nuevas reservas aunque no exista adaptador comercial |
| Cierre sin confirmación suficiente | Conserva el cupo completo, incluyendo recompensa de subasta sin adjudicación resuelta |
| Cierre verificado con órdenes pendientes | Libera solo fragmentos no reservados; conserva RESERVED y RECONCILIATION_REQUIRED |
| Cierre verificado sin compromisos | OPEN/CLOSING→CLOSED; no se puede reabrir mediante configureCap |
| Orden nueva | RESERVED o REJECTED; nunca espera una futura ampliación de presupuesto |
| Observación de incertidumbre | RESERVED→RECONCILIATION_REQUIRED, sin liberar fondos ni afirmar pago |
| Resolución con evidencia | RESERVED/RECONCILIATION_REQUIRED→DELIVERED o CANCELLED |
| Estado terminal | No resucita; replay conserva la identidad y no vuelve a acreditar |

`MarketPurchaseEvidencePort.canReleaseClosedOffer` devuelve false por defecto.
Solo un futuro adaptador acordado puede confirmar cierre y ausencia de una
adjudicación todavía pendiente. Los fakes ejercitan ambos resultados. Una consulta
no interpreta reserva, cierre local o entrega financiera como confirmación de pago.

Cada cupo AUCTION representa una recompensa financiera interna: una sola orden
puede estar reservada/incierta/entregada. No se divide la misma recompensa entre
referencias de adjudicación distintas. El mapeo de productos, subastas de múltiples
premios y stock comercial a esos cupos debe acordarse en B8, sin convertir esta
regla interna en un supuesto wire contract de Mercado.

Las lecturas separan compromiso remanente, reserva, disponibilidad para nuevas
órdenes, restricción y entrega histórica. Congelado incluye la parte reservada
congelada; entregado es histórico y no se suma al saldo remanente. Un cupo
CLOSING/CLOSED o una recompensa ya adjudicada no ofrece nueva disponibilidad.

### Corrección necesaria de B2/B3

Las regresiones reprodujeron una doble liberación: el primer `prepare` canónico
trataba una reserva MARKET_ORDER de un cupo financiado por LEGACY_UNKNOWN como
una retención consolidada del corte. La retiraba antes de `deliver`, que luego la
retiraba otra vez. La reserva del cupo quedaba negativa y un cierre posterior podía
retirar asignación de más. Ahora `CreditLedgerJournal.prepare` procesa únicamente
ubicaciones sin cap_id; las reservas comerciales conservan su identidad y retención.
Las verificaciones nuevas rechazan cupos con A<0, R<0 o R>A, además de comprobar
conciliación canónica y C/R efectivos no negativos por partida.

### Matriz P0 ejercitada

Las pruebas usan PostgreSQL real, conexiones/transacciones independientes y
barreras de inicio; no sincronizan las carreras mediante sleep.

| Cruce / garantía | Evidencia de integración |
|---|---|
| Congelación selectiva | ADMIN, dos profesores, varios alumnos, compra protegida y dos cupos; el otro origen continúa utilizable |
| Freeze vs reserva | Admisión serializada; fuente congelada no permite otro despacho |
| Freeze vs liquidación expuesta | Se conserva el consumo canónico y se restringe solo el remanente |
| Freeze vs compra | Entrega única previa al freeze o reserva retenida; no desaparece capacidad |
| Freeze vs sustitución | Una versión gana; F ADMIN+docente y A se conservan |
| Reactivación vs freeze | Una versión gana; replay no crea financiación |
| Compra vs reducción | Solo puede retirarse capacidad gratuita; el derecho comprado sobrevive |
| Dos compras / última capacidad | Una RESERVED y otra REJECTED; una sola adquisición |
| Dos adjudicaciones | Una sola recompensa reservada/entregada aunque el remanente permita otro importe |
| Cierre vs reserva / entrega | CLOSED o CLOSING con compromiso durable; sin liberar o entregar dos veces |
| Sustitución con exposición | Conserva R de inferencia, R de orden y derechos; ajustes posteriores restituyen la partida respaldante correcta |
| Sustitución de respaldo no asignado | Mueve el respaldo de una reserva expuesta sin acreditar A; el ajuste tardío restituye el derecho a la partida original, conservando su restricción |
| Respuesta de commit perdida | Consulta DELIVERED y replay por la misma identidad, sin segunda acreditación |
| Fallo de persistencia en cierre | Rollback de estado, capacidad y comando; retry seguro con la misma clave |

No se agregaron migraciones ni dependencias. V199–V203 permanecen intactas
(hashes comparados con el checkpoint inicial); Flyway aplicó 169 migraciones
válidas hasta V203 sobre PostgreSQL efímero. Las capacidades nuevas siguen
deshabilitadas para usuarios reales.

### Archivos del incremento

- `MarketCapacityPort`, `MarketPurchaseEvidencePort`: exclusivamente frontera interna.
- `CreditMarketLifecycle` (nuevo), `JdbcMarketCapacity`, `CreditMarketCommands`:
  cierre, incertidumbre, consulta y terminalidad con journal e idempotencia existentes.
- `JdbcFundingBacking`, `CreditBackingSubstitution`: retiro irreversible del respaldo
  sustituido, FIFO original y movimiento determinista de reservas.
- `CreditLotPositions`: consulta común de posiciones y mapeo sin duplicación.
- `CreditLedgerJournal`: corrección puntual de reservas comerciales durante prepare.
- `CreditProvenanceIT`: regresiones financieras, concurrencia y fallos transaccionales.
- Este documento: continuidad y evidencia. No se modificaron los controladores ni
  los contratos HTTP B4/B6 durante este incremento.

### Evidencia ejecutada del cierre

Rondas secuenciales, sin procesos Maven simultáneos sobre los mismos targets:

| Ronda | Resultado comprobado | Log local fuera del repositorio |
|---|---|---|
| Regresión amplia | 49 unitarias/HTTP/contrato + 185 PostgreSQL, cero fallos/errores/skips; Checkstyle y PMD aprobados | `credit-b57-regression.log` |
| Revalidación después de corregir replay terminal y ampliar aserciones de congelación | 64 CreditProvenanceIT, cero fallos/errores/skips; Checkstyle y PMD aprobados | `credit-b57-final.log` |
| Sustitución de respaldo no asignado expuesto y ajuste tardío | 1 regresión PostgreSQL adicional, cero fallos/errores/skips; Checkstyle y PMD aprobados | `credit-b57-collateral.log` |

Se ejercitaron **235 casos distintos**: 49 unitarios/HTTP y 186 de integración
(CreditProvenanceIT: 65, EconomicLedgerIT: 74, CourseBudgetControllerIT: 41,
AllocationReplayIsolationIT: 6). La suite de procedencia tenía 42 casos al comenzar;
se añadieron 23, sin quitar pruebas anteriores. El último caso se ejecutó separado,
después de revalidar los otros 64; no se cuenta el rerun como casos distintos.

Comandos ejecutados desde la raíz (PowerShell, wrapper Windows):

```powershell
.\mvnw.cmd -pl app -am test failsafe:integration-test failsafe:verify checkstyle:check pmd:check '-Dtest=CreditFundingHttpTest,CreditEconomyReadHttpTest,CreditEconomyContractTest,CreditEconomyExceptionAdviceTest,CreditFundingServiceTest,CourseBudgetServiceTest,BulkCreditTopUpsTest,PurchaseApplicationTest,CreditLotAllocatorTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dit.test=CreditProvenanceIT,EconomicLedgerIT,CourseBudgetControllerIT,AllocationReplayIsolationIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
.\mvnw.cmd -pl app -am test-compile failsafe:integration-test failsafe:verify checkstyle:check pmd:check '-Dit.test=CreditProvenanceIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
.\mvnw.cmd -pl app -am test-compile failsafe:integration-test failsafe:verify checkstyle:check pmd:check '-Dit.test=CreditProvenanceIT#substitutionTransfersExposedUnassignedCollateralWithoutRecreditingConsumedTeacherFunds' '-Dfailsafe.failIfNoSpecifiedTests=false'
git diff --check
```

Las rondas iniciales fallaron y reprodujeron la doble liberación corregida arriba;
también se corrigieron infracciones Checkstyle/PMD en código, sin tocar sus reglas.
Los tres logs finales indican BUILD SUCCESS. El baseline `.code_quality` y los
plugins versionados están presentes e intactos. `git diff --check` está aprobado.
No se ejecutaron `clean compile`, el lifecycle integral `verify` ni el reporte final
JaCoCo en esta ejecución: corresponden al próximo B9. `failsafe:verify` seleccionado
no equivale a ese gate ni acredita cobertura global del 90% o RAG del 97%.

### Cierre, compatibilidad y pendientes

B5 y B7 no conservan pendientes P0/P1 conocidos en el alcance financiero interno.
Los tests verifican compras con deuda residual, protección pendiente, liberaciones,
ajustes y reservas expuestas, sin cambiar reglas funcionales. La corrección de
prepare fue necesaria para B7; las regresiones del ledger y de endpoints anteriores
pasaron. Se preservan legacy/TRACKING, PUT ADMIN, aislamiento y autorización B4/B6,
tratamiento personal/institucional, y rutas nuevas deshabilitadas por defecto.

No se realizó una prueba de carga prolongada de fragmentación elevada (P2);
medir contención/rendimiento sigue siendo una validación adicional, sin sustituir
el gate B9 ni presentar los cruces probados como todas las intercalaciones posibles.
No se identifica un bloqueo interno conocido para comenzar B9.

La activación sigue condicionada a permisos efectivos concedidos por Identity,
transición frontend y rollout autorizado. La integración B8 necesita identidad y
autorización técnica reales, evidencia de cierre/adjudicación, protocolo de monedas,
recuperación y compensación acordados con Mercado/Accounting/Gateway. Sin ese
adaptador no hay entrega comercial productiva y el cierre no libera compromisos.
Los fakes no verifican cobros ni constituyen una integración real.

Estado Git al cerrar: rama `feature/g03-credit-economy`, HEAD original
`012ae25c21278385f266e10d261b59fa5e18c6e4`, 21 archivos tracked modificados y
57 untracked (78 archivos de trabajo en total). El incremento cambió 10 archivos
del checkpoint y añadió `CreditMarketLifecycle`; el resto se preservó. No hubo
commits, push, PR, despliegues, activaciones ni operaciones sobre bases persistentes.
El checkpoint inicial conserva el estado anterior al incremento y sus instrucciones
de recuperación; no se sobrescribió con el estado final.

## B9 — Validación integral (gate aprobado sobre el árbol final)

La revisión parte del árbol completo sin commits, rama
`feature/g03-credit-economy`, HEAD `012ae25c21278385f266e10d261b59fa5e18c6e4`.
Se verificaron las 77 copias y sus hashes del checkpoint inicial: cero diferencias
respecto de su manifest. No se restauró ni modificó ese checkpoint. Inventario
inicial de esta ejecución: 21 tracked modificados y 57 untracked; registro completo
en `credit-b9-initial-status.txt`.

### Revisión focalizada B0/B1 y compatibilidad

- ADR-031, USD/CREDITS_V1, financiación independiente, cobertura de deuda,
  protección y procedencia conservan las decisiones aprobadas. Se corrigió texto
  desactualizado del ADR que todavía describía B4/B6 como futuro; no se cambiaron
  decisiones de dominio.
- V199–V203 permanecen aditivas, ordenadas e intactas. El corte es explícito;
  las consultas no incorporan cohortes. TRACKING mantiene origen desconocido sin
  fabricar financiación. Las guardas diferidas de MANAGED concilian comandos,
  journal, proyecciones y hechos canónicos al commit.
- El PUT ADMIN legacy conserva total absoluto; la guarda de aportes independientes
  devuelve `409 economic_contract_upgrade_required` sin escrituras parciales.
  MANAGED exige referencia de transición; no hay comando público de activación.
- Los controladores v2 requieren `llm.credits.http-enabled=true` expresamente;
  el valor no existe en la configuración principal. Exigen identidad humana,
  organización, Courses y permisos efectivos frescos en modo ON. No conceden
  las capacidades nuevas en Identity ni aceptan M2M mediante roles.
- No se reinterpretan DTO anteriores ni el tratamiento personal/institucional.
  Las lecturas nuevas separan disponible contable y utilizable y excluyen datos
  privados de credenciales. La frontera comercial sigue siendo un puerto sin
  adaptador productivo.

Corrección de contrato demostrada: V202 y la entrega financiera ya permiten
`MARKET_PURCHASE`, que puede aparecer en el historial existente `AiBudgetCredit`;
su enum OpenAPI todavía omitía ese valor. Se agregó sin eliminar orígenes anteriores,
documentando la transición de consumidores estrictos. La prueba
`publishedHistoryAcceptsPurchasedOriginWithoutRemovingLegacyOriginsOrInventingHumanActors`
valida el esquema contra el DTO serializado y el actor técnico sin usuario ficticio.
No se cambió ningún contrato ajeno ni se habilitaron compras.

La primera ronda `verify` detectó además dos defectos de B4/B6 que no estaban
cubiertos por las suites focalizadas anteriores:

1. Las respuestas v2 exponían records del puerto de aplicación y los campos nuevos
   no seguían snake_case. `SnakeCaseHttpContractTest` falló. Se agregó el adaptador
   `CreditEconomyResponses` con records web y mapeo sin cálculos, y nombres Jackson
   explícitos para los campos compuestos. Los comandos v2, ejemplos y pruebas HTTP
   se alinearon a `amount_usd`, `source_version`, `cohort_version`, etc. Las rutas
   todavía no habilitadas no adquieren aliases camelCase; v1 no cambia.
2. `ContractCoherenceTest` solo leía los dos contratos históricos y no el documento
   aditivo referenciado por el OpenAPI principal. Se añadió ese documento como
   entrada del mismo analizador snake_case/coherencia. No se cambiaron excepciones,
   límites ni criterios; ahora se verifica también el contrato propio de Créditos.

La ronda inicial terminó con exit code 1: 9.594 unitarias descubiertas en el reactor,
2 fallos de contrato, 0 errores y 18 skips. No llegó a Failsafe ni JaCoCo. Los datos
por suite quedaron en `credit-b9-first-test-metrics.json`.
La nueva regresión MARKET_PURCHASE se agregó cuando esa compilación ya estaba
iniciada y no quedó incluida; la ronda corregida deberá acreditar su ejecución.

La primera compilación focalizada de la prueba nueva falló porque se había usado
Jackson YAML, ausente del classpath. Se corrigió usando SnakeYAML existente, sin
dependencias nuevas (`credit-b9-contract-regression.log`). La siguiente ronda
aprobó 18 casos de contrato/HTTP, incluidos ambos guards y MARKET_PURCHASE; en
PostgreSQL aprobó 64/65. El caso HTTP restante aún compilaba un fixture con
`amountUsd` y recibió 400. Se corrigió ese literal escapado y se repite ese caso
transaccional con los controles de calidad (`credit-b9-http-persistence-regression.log`).
Estos intentos no acreditan todavía un gate integral aprobado.

La repetición del recorrido HTTP transaccional aprobó su caso PostgreSQL. Los
errores siguientes de Checkstyle/PMD se corrigieron en los DTO nuevos: Javadoc
completo, componentes de identidad/importes/estado aplanados con JsonUnwrapped,
factory de cohorte utilizada y constante del nombre de importe. No se eliminaron
documentación, reglas, supresiones ni verificaciones. La forma JSON pública plana
se conserva y el test propio verifica recursivamente esos componentes contra el
contrato, incluyendo sus esquemas.

Validación focalizada definitiva antes de repetir el gate:

- `credit-b9-wire-final.log`: 18 casos de contrato/HTTP, cero fallos, errores o
  skips; exit code 0. Incluye ambos guards y el nuevo origen MARKET_PURCHASE.
- `credit-b9-quality-final.log`: Checkstyle y PMD aprobados; exit code 0.
- El caso transaccional PostgreSQL se aprobó en
  `credit-b9-http-persistence-regression.log`; esa ejecución terminó con exit code 1
  únicamente por Javadoc, corregido y revalidado en la ronda de calidad anterior.

El código, tests, contratos y configuraciones del incremento quedaron registrados
con SHA256 en `credit-b9-validation-manifest.json` (83 archivos).
Ese manifest excluye la documentación Markdown que se actualizará con resultados;
no reemplaza el checkpoint recuperable ni contiene contenidos de credenciales.

### Gates

Se ejecutan secuencialmente desde la raíz, sin filtros ni omisiones de tests:

```powershell
git diff --check
.\mvnw.cmd clean compile
.\mvnw.cmd verify
.\mvnw.cmd jacoco:report
```

La repetición final de `verify` usará `-Dintegration=true`: la ronda por defecto
omite `FlywaySchemaTest`, `V1IsolatedSchemaTest` y varias integraciones históricas
condicionadas por esa propiedad. Habilitarlas amplía la verificación; no excluye
tests ni cambia configuración versionada. Todas usan Testcontainers propios.
Se documentarán por separado los skips optativos por modelos, corpus o proveedores
externos no configurados; no se habilitan llamadas reales para obtener verde.

Estado registrado cuando se interrumpió la ejecución anterior (se conserva como historia;
el resultado de esa ronda y el gate final están en las secciones siguientes):

| Gate | Estado actual | Evidencia local |
|---|---|---|
| `git diff --check` | Aprobado antes de comenzar | Se repetirá sobre el árbol final |
| `clean compile` final | Exit code 0, reactor completo, 01:03 min | `credit-b9-clean-compile-final.log` |
| `verify -Dintegration=true` final | En ejecución; no se considera aprobado | `credit-b9-verify-final.log` |
| `jacoco:report` | Pendiente después de verify | No hay cobertura integral final acreditada todavía |

No se modificaron reglas, exclusiones, thresholds ni configuraciones de calidad.
Están presentes los XML versionados y plugins Checkstyle/PMD; se conservarán los
gates de instrucciones 90% bundle/dominio y 97% del dominio RAG.
La compilación limpia final eliminó los reportes y datos JaCoCo anteriores; la
cobertura final provendrá de la suite integral repetida sobre código estable.

### Resultado de la segunda ronda `verify -Dintegration=true` (falló)

La ejecución interrumpida siguió activa tras el corte de la sesión anterior (Maven
lanzado por `cmd.exe /c mvnw.cmd verify -Dintegration=true` a las 00:22:12, sin
capturar exit code). No se inició otro Maven mientras corría. Antes de evaluarla se
comprobó que el árbol no había cambiado desde su inicio: los 83 hashes de
`credit-b9-validation-manifest.json` coincidían y solo este Markdown era posterior.

Log: `credit-b9-verify-final.log`. Terminó 01:18:02, 55:47 min,
**BUILD FAILURE** (exit code no registrado; el veredicto proviene de Maven y de
`failsafe:verify`):

- Surefire: todo verde (`app` 9.524 / 0 / 0 / 10 skips; providers 45, 8 y 18 con
  2 skips ONNX). Checkstyle 0 violaciones y PMD aprobado en todos los módulos.
- Failsafe `app`: 1.919 ITs, **11 fallos**, 0 errores, 2 skips. Los 11 fallos eran
  `GatewayEconomicUpgradeIT` (10 baselines integrados + upgrade desde develop).
- JaCoCo `report`/`check` de `app` no se ejecutaron: el build se detuvo en
  `failsafe:verify`. No hubo cobertura acreditada en esa ronda.

Causa: `GatewayEconomicUpgradeIT` (solo corre con `-Dintegration=true`, por eso las
rondas focalizadas y la primera ronda por defecto no lo detectaron) fija la lista
exacta de migraciones pendientes y `current == 198`. Con V199–V203 la aserción sobre
`info().pending()` falla **antes** de `migrate()`, de modo que el upgrade histórico
de las migraciones nuevas todavía no estaba demostrado. Clasificación: contrato de
migraciones del test, no defecto funcional ni de infraestructura.

Corrección (mínima, siguiendo la convención que usó V198 en `dcabfdc9b`): se
extendieron las once listas esperadas con 199–203, `current` pasa a `203` y el
comentario de versiones menciona ADR-031. No se quitaron casos, baselines ni
aserciones; V199–V203 y las migraciones previas no se modificaron.

Prueba focalizada: `mvnw -pl app -am test-compile failsafe:integration-test
failsafe:verify -Dintegration=true -Dit.test=GatewayEconomicUpgradeIT`, log
`credit-b9-upgrade-it.log`: 12/12 aprobadas, BUILD SUCCESS, **exit code 0**. Ahora
sí ejecuta `migrate()` y `validate()` de V199–V203 sobre cada baseline con filas
legacy, sin `outOfOrder`, preservando checksums históricos y filas de `ai_call_log`.

### Gate final sobre el árbol corregido — aprobado

Script secuencial con exit code de cada paso:
`credit-b9-gate2-summary.txt`. Logs `credit-b9-gate2-*.log`
(UTF-16, por la redirección de PowerShell 5) y copias `*.utf8.log`.

| Gate | Resultado | Duración |
|---|---|---|
| `git diff --check` | exit 0 (solo avisos LF→CRLF de Git) | — |
| `mvnw.cmd clean compile` | exit 0, BUILD SUCCESS, reactor completo | 01:11 min |
| `mvnw.cmd verify -Dintegration=true` | exit 0, BUILD SUCCESS | 51:20 min |
| `mvnw.cmd jacoco:report` | exit 0, BUILD SUCCESS | 19,7 s |

Pruebas del `verify` final:

| Módulo / fase | Ejecutadas | Fallos | Errores | Skips |
|---|---:|---:|---:|---:|
| `llm-provider-spi` | 45 | 0 | 0 | 0 |
| `llm-provider-fake` | 8 | 0 | 0 | 0 |
| `llm-provider-onnx-local` | 18 | 0 | 0 | 2 |
| `llm-service` Surefire | 9.524 | 0 | 0 | 10 |
| `llm-service` Failsafe | 1.919 | 0 | 0 | 2 |
| `lab-fake-gateway` | 40 | 0 | 0 | 0 |
| `llm-platform-fixtures` | 23 + 26 | 0 | 0 | 0 |

Incluye CreditProvenanceIT 65, EconomicLedgerIT 74, CourseBudgetControllerIT 41,
AllocationReplayIsolationIT 6, GatewayEconomicUpgradeIT 12, FlywaySchemaTest 5,
V1IsolatedSchemaTest 1, CreditEconomyContractTest 3 (con MARKET_PURCHASE),
ContractCoherenceTest 3 y SnakeCaseHttpContractTest 1 (0 violaciones).
Checkstyle: 0 violaciones en todos los módulos. PMD: aprobado, sin fallos.

Skips (14), todos condicionados explícitamente y ajenos a Créditos; no se cuentan
como aprobados:

| Test | Skips | Condición |
|---|---:|---|
| `OnnxTextEmbedderRealModelTest` | 2 | `LLM_ONNX_LOCAL_MODEL_PATH` (modelo local) |
| `RagQualityCalibrationIT` | 2 | `LLM_ONNX_LOCAL_MODEL_PATH` |
| `RagAlertsPromtoolTest` | 1 | promtool/Docker no visibles para el `bash` usado |
| `ModerationCorpusGateTest` / `ModerationSeverityCalibrationGateTest` | 2 / 2 | corpus sin respuestas grabadas (H05-04) |
| `ModerationCorpusReportTest` | 1 | corpus sin respuestas grabadas |
| `ModerationProviderRecorderTest` | 2 | API keys reales de moderación |
| `ModerationReplayGeneratorTest` | 1 | `MODERATION_REPLAY_GENERATE=true` |
| `OpenAnswerJudgeRecorderTest` | 1 | `LLM_OPEN_ANSWER_EVAL_API_KEY` |

No se descargaron modelos ni se llamaron proveedores reales. Las integraciones con
PostgreSQL/Kafka usaron Testcontainers efímeros.

JaCoCo (`app/target/site/jacoco/jacoco.csv`, unit + IT acumulados; `jacoco:check`
"All coverage checks have been met"):

| Alcance (INSTRUCTION) | Cobertura | Umbral |
|---|---:|---:|
| BUNDLE `llm-service` | 96,24 % (272.223/282.853) | 90 % |
| `domain` | 92,54 % | 90 % |
| `domain.rag` | 98,39 % | 97 % |
| `domain.ai.economy.credits` | 98,68 % | — |
| `application.model.credits` | 100 % | — |
| `adapter.out.persistence.economy.credits` | 95,52 % | — |
| `adapter.out.persistence.credits` | 97,33 % | — |
| `adapter.in.web.dto.credits` | 91,35 % | — |

Controladores v2, `CreditEconomyAdvice`, `CreditEconomyResponses` y
`CreditCommitments` 100 %; `CreditEconomyAuthorization` 96,1 %;
`CourseBudgetService` 99,2 %. Umbrales, reglas y exclusiones sin cambios.

### Compatibilidad comprobada sobre el árbol final

- PUT ADMIN legacy y `409 economic_contract_upgrade_required`: CourseBudgetServiceTest,
  CourseBudgetControllerIT y el contrato documentado (OpenAPI 4.36.0, aditivo).
- Rutas v2: `@ConditionalOnProperty(llm.credits.http-enabled=true)`; la propiedad no
  existe en la configuración principal. DTO v2 snake_case con 0 violaciones.
- `MARKET_PURCHASE` agregado al enum de `AiBudgetCredit` sin quitar orígenes previos.
- Los DTO/contrato nuevos no exponen secretos, fingerprints ni referencias Vault.
- V199–V203 son archivos nuevos; ninguna migración anterior figura modificada en Git.
- Journal ↔ ledger: `credit_positions_match`/`credit_facts_match` en CreditProvenanceIT
  y EconomicLedgerIT. Keys personales/institucionales: suites existentes en verde.
- La frontera Mercado/Accounting es un puerto con fakes de prueba; no es integración.

### Estado al cierre de B9

| Nivel | Estado |
|---|---|
| A. Núcleo B0–B7 implementado y validado técnicamente | Sí, sobre el árbol final con el gate integral |
| B. Rama preparada para revisión / eventual PR | Técnicamente sí; falta commit, revisión humana y aprobación de migraciones/contratos |
| C. Integración real Mercado/Accounting (B8) | No; requiere acuerdos externos |
| D. Habilitación productiva | No; requiere grants de Identity, transición frontend, rollout autorizado e inventario de bases persistentes |

Git al cierre: rama `feature/g03-credit-economy`, HEAD `012ae25c…` sin cambios,
23 tracked modificados (los 21 iniciales, `ContractCoherenceTest` y
`GatewayEconomicUpgradeIT`) y 58 untracked (incluye `CreditEconomyResponses`).
Sin commits, stash, push, PR, merge, despliegues ni operaciones sobre bases persistentes.
AGENTS.md y CLAUDE.md intactos.

## Frontera comercial externa (B8) — bloqueada por contratos externos (2026-11-01)

B0–B7 deben usar interfaces internas y fakes de pruebas. B8 depende de Mercado,
Accounting y Gateway/Identity: no están acordados endpoints, scopes, eventos,
captura de monedas ni compensación. No se implementan clientes/listeners externos
supuestos. Ningún test fake acredita integración comercial real.

### Relevamiento de contratos reales

Se clonaron en solo lectura (fuera del repo, sin modificar nada) las ramas `develop` de
`tpi-market` (`a993486`, 2026-10-31), `tpi-accounting` (`90cfda8`), `tpi-api-gateway`
(`434149d`) y `tpi-users` (`c5a9a66`), y se buscaron issues/PRs en esos repos y en `tpi-llm`.
Un clon local antiguo de `tpi-market` es el esqueleto inicial (2026-09-30) y no sirve como fuente.

| Operación necesaria | Mercado | Accounting | Gateway / Identity |
|---|---|---|---|
| Crear/identificar orden comercial | Existe para sus ítems (`order_id`, saga) | — | — |
| Oferta de Créditos de IA | **No existe**: `ItemType` = SHIELD, BOOST_XP, BOOST_COINS, LIFE | — | — |
| Reservar capacidad en LLM antes del cobro | **No existe** paso hacia LLM | — | — |
| Comprador y cohorte de la orden | En su orden; no se envía a LLM | — | — |
| Autorizar / cobrar monedas | Lo orquesta Mercado | Holds `CREATE`/`CONFIRM` | — |
| Consultar pago | Vía Accounting | `GET /holds/{holdId}` | — |
| Cancelar / devolver | `HOLD_RELEASE` antes de confirmar | **No hay devolución de un hold confirmado por compra** (`COINS_REVERSAL` es solo de desafíos) | — |
| Confirmar entrega | Solo Inventario o `ITEM_CONFIRMED`→Accounting | — | — |
| Resultado incierto | Consulta de orden propia | Consulta de hold | — |
| Cierre de oferta / adjudicación | `AuctionClosed` como aviso; endpoints de estado de oferta retirados (#337) | — | — |
| Identidad técnica Mercado→LLM | — | — | **No existe** scope ni audiencia |
| Capacidades humanas `llm.funding-*`, `llm.market-capacity.write` | — | — | **No existen** en el catálogo (sí `llm.budget.*`, `llm.my-budget.read`) |

Conclusión: **B8 no es implementable** sin inventar contratos. Las dependencias exactas, la
secuencia propuesta (reservar en LLM → cobrar en Accounting → entregar en LLM) y las preguntas a
cada dueño están en [requisitos a otros micros, sección D](../contracts/requisitos-a-otros-micros.md#d-requisitos-comerciales-de-la-economía-de-créditos-b8).

### Qué se hizo y qué se decidió no hacer

- No se agregaron adaptadores HTTP/Kafka, listeners, tópicos, scopes en `tpi-integration.yml`
  ni implementaciones de `MarketPurchaseEvidencePort`. Sin implementación, `JdbcMarketCapacity`
  falla cerrado (`Commercial adapter is pending team agreement`) y `canReleaseClosedOffer` es `false`.
- No se expone una API humana de cupos: `MarketCapacityPort.Cap` exige el `offerReference` de una
  oferta de Mercado que no existe, y un cupo creado hoy no podría liberarse sin evidencia
  comercial de cierre. Exponerla comprometería financiación de forma irreversible.
- No hizo falta código nuevo en LLM: las operaciones internas que el contrato propuesto necesita
  (reservar, entregar, cancelar, incierto, consulta por orden, cierre) ya existen y están probadas.
- Documentación necesaria para revisión y consumidores:
  - [requisitos a otros micros](../contracts/requisitos-a-otros-micros.md): sección D y preguntas 10–13.
  - [creditos-estudiantes](../contracts/equipos/creditos-estudiantes.md) y
    [handoff](../contracts/equipos/handoff-integracion-creditos.md): aviso de 409 y `MARKET_PURCHASE`.
  - [ADR-031](../00-gobierno-y-evolucion/adr/ADR-031-economia-creditos-por-partidas.md), estado y enlace;
    entrada ADR-031 en [decisiones y pendientes](../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md).
  - [registro 2026-11-01](../registro/2026-11-01-economia-creditos-por-partidas.md) y su fila en el índice.

### Revisión del diff para el PR

- 87 archivos: 28 tracked modificados y 59 nuevos, todos bajo `app/` o `docs/`. Ningún módulo
  `provider-*`, `lab`, fixtures, CI, `pom.xml`, `.code_quality`, AGENTS.md ni CLAUDE.md.
- Sin logs, binarios ni archivos temporales. Escaneo de formatos de secretos sin coincidencias.
- Las rutas personales a los logs se eliminaron antes de commitear; solo se conservan los
  nombres de archivo como referencia (ver la nota del inicio).
- Migraciones: V199–V203 nuevas y aditivas; la siguiente libre es V204 y no hace falta. Riesgos
  de rendimiento a revisar en el PR, sin cambio de código en esta ronda:
  - V200/V201 agregan triggers `AFTER INSERT/UPDATE` sobre `gateway_economic_operations`,
    `_requests`, `_attempt_balances`, `_entries` y `_accounts`, y constraint triggers diferidos sobre
    `course_ai_budget` y `student_ai_allocation`. Para cohortes no incorporadas terminan
    enseguida (`IF NOT FOUND THEN RETURN`), pero pagan `to_jsonb(NEW)` y una o dos búsquedas por
    índice en cada escritura del ledger. No hubo prueba de carga.
  - V202 recrea dos `CHECK` de `student_ai_allocation`: valida la tabla completa bajo lock al desplegar.
- Flags: `llm.credits.http-enabled` ausente; no hay endpoint de activación MANAGED.

### Propuesta de commits (sin crear)

Los archivos están muy acoplados (`CreditProvenanceIT` ejercita todos los bloques). Los commits
intermedios **no se compilaron por separado**; si el revisor exige que cada uno compile, conviene
un único commit o squash al mergear.

| # | Mensaje | Archivos |
|---|---|---|
| 1 | `docs(credits): fijar financiación, cobertura y compatibilidad` | ADR-031, este documento, registro + índice, decisiones y pendientes |
| 2 | `feat(credits): registrar financiación y procedencia en USD` | V199–V203, `domain/ai/economy/credits/*`, puertos `CreditProvenancePort`, `Funding*Port`, `CreditEconomyQueryPort`, `adapter/out/persistence/economy/credits/*`, `CreditCommitments` y sus tests de dominio/puerto |
| 3 | `feat(credits): conectar writers y ledger con la procedencia` | Los 15 `main` modificados (`CourseBudgetService`, `CourseBudgetRepository`, `BulkCreditTopUps`, `IndividualBudgetCredits`, `EconomicAccounts`, `EconomicSql`, `JdbcEconomicLedgerAdapter`, floors, `NewAllocation`, puertos, `ApiExceptionHandler`, `CreditCoursePoolResponse`), `CourseBudgetServiceTest`, `BulkCreditTopUpsTest`, `EconomicLedgerIT`, `AllocationReplayIsolationIT`, `GatewayEconomicUpgradeIT`, `CreditProvenanceIT` |
| 4 | `feat(credits): mercado interno y respaldo docente` | `MarketCapacityPort`, `MarketPurchaseEvidencePort` (si no quedaron en 2) |
| 5 | `feat(api): exponer contribuciones y lecturas v2 deshabilitadas` | Controladores v2, `CreditEconomyAdvice`, `CreditEconomyResponses`, `CreditEconomyAuthorization`, `CreditFundingService`, sus tests HTTP/contrato, `develop-route-roles.tsv`, `ContractCoherenceTest`, OpenAPI 4.36.0, `credit-economy.openapi.json`, `credit-economy-authorization.md` |
| 6 | `docs(contracts): requisitos B8 y aviso a consumidores de créditos` | `requisitos-a-otros-micros.md`, `creditos-estudiantes.md`, `handoff-integracion-creditos.md` |

PR: rama `feature/g03-credit-economy` → `develop` (cumple el patrón de §6.A). El título y la
descripción deben decir que **no** habilita nada, listar V199–V203 para aprobación explícita y
enlazar la sección D de requisitos como bloqueo de B8.

### Gate sobre el árbol final de esta ronda (87 archivos)

Esta ronda solo cambió documentación. Igual se repitió el gate completo, con el mismo script
secuencial que registra el exit code de cada paso (`credit-b9-gate3-*` y `credit-b9-gate4-*`
fuera del repositorio).

**Intento 1 (02:37, falló).** `verify -Dintegration=true` terminó con exit 1, con 1.919 ITs, 0
fallos y **1 error**: `JdbcVerificationRepositoryIT.retryUpdatesTheSingleResultRowForAWindow`
(`NoSuchElementException` en `claimNext(...).orElseThrow()`). Causa: `CalibrationVerificationWorker` es un
`@Scheduled` (`llm.calibrations.verification-poll-ms`, 5 s) sin condición, activo en el contexto
compartido de los IT, y puede reclamar la ventana `QUEUED` que el test acaba de insertar antes de
que el test la reclame. Es una carrera intermitente que ya existía en develop, ajena a Créditos:
ni el test ni el worker están en este diff, y el mismo código pasó en el gate anterior y en
el siguiente. **No se corrigió** por estar fuera de alcance (AGENTS.md §3.4); se reporta. Una
corrección posible, para otra PR: fijar un `verification-poll-ms` muy alto en ese IT o reclamar con
un `now` anterior al de cualquier otra ventana.

**Intento 2 (03:26, aprobado), sin cambios en el árbol:**

| Gate | Resultado |
|---|---|
| `git diff --check` | exit 0 |
| `mvnw.cmd clean compile` | exit 0 |
| `mvnw.cmd verify -Dintegration=true` | exit 0, BUILD SUCCESS, 32:30 min |
| `mvnw.cmd jacoco:report` | exit 0 |

| Fase | Ejecutadas | Fallos | Errores | Skips |
|---|---:|---:|---:|---:|
| Providers (spi, fake, onnx-local) | 45 + 8 + 18 | 0 | 0 | 2 |
| `llm-service` Surefire | 9.524 | 0 | 0 | 10 |
| `llm-service` Failsafe | 1.919 | 0 | 0 | 2 |
| `lab-fake-gateway` / `llm-platform-fixtures` | 40 / 23 + 26 | 0 | 0 | 0 |

Los skips son los mismos 14 condicionados de la tabla anterior. Checkstyle 0 violaciones (10
módulos), PMD sin fallos, snake-guard 0 violaciones y `jacoco:check` "All coverage checks have been
met". JaCoCo: BUNDLE **96,24 %**, `domain` 92,54 %, `domain.rag` 98,39 %,
`domain.ai.economy.credits` 98,68 %, `adapter.out.persistence.economy.credits` 95,47 %.

Git: rama `feature/g03-credit-economy`, HEAD `012ae25c…`, 28 tracked modificados y 59 nuevos,
sin commits, stash, push, PR, merge ni despliegues. AGENTS.md y CLAUDE.md intactos. Después del
gate solo se editó este documento, que ningún test ni build lee.

## Commits locales y divergencia con develop (2026-11-01)

### Commits

El trabajo quedó en cuatro commits locales sobre `012ae25c…`, sin push. Los tres de código se
armaron sobre la base en un árbol temporal y se compilaron antes de crearse (main, tests,
Checkstyle y PMD, exit 0 para el 1 y para el 1+2). El árbol de código del commit 3 es
byte a byte el que aprobó el gate integral. Los intermedios no corrieron la suite completa.

| # | Commit | Contenido |
|---|---|---|
| 1 | `feat(credits): registrar financiación y procedencia por partidas en USD` | V199–V203, dominio, puertos, adaptadores JDBC de procedencia, financiación, respaldo y Mercado interno; tests de dominio, puertos y `GatewayEconomicUpgradeIT` (43 archivos) |
| 2 | `feat(credits): conectar writers y ledger con la procedencia sin romper el PUT legacy` | Writers y ledger existentes, piso, 409 legacy y sus tests (19) |
| 3 | `feat(api): exponer contribuciones, respaldo y lecturas de Créditos v2 apagadas` | Controladores v2, autorización, DTO, OpenAPI 4.36.0, contrato propio y tests HTTP/contrato/`CreditProvenanceIT` (17) |
| 4 | `docs(credits): ADR-031, continuidad, registro y requisitos B8` | Documentación (8) |

No se separaron "aportes", "respaldo" y "cupos" en commits propios: comparten adaptadores
(`CreditRecording`, `CreditCommandJournal`, `CreditLotPositions`) y `CreditProvenanceIT` los
ejercita juntos, así que el corte habría sido artificial o habría dejado commits que no compilan.

### Divergencia con `origin/develop`

`git fetch origin develop`: `origin/develop` = `10def870…`, **108 commits** por delante de la base
común `012ae25c…`. No se hizo merge ni rebase. `git merge-tree` (sin escribir en el worktree):

| Archivo | Situación |
|---|---|
| `db/migration/V199__backfill_rag_rows_organization.sql` (develop) | **Versión Flyway duplicada** con nuestra `V199__credit_economy_provenance.sql`. Git no la marca como conflicto porque los nombres difieren; Flyway fallaría al arrancar |
| `it/GatewayEconomicUpgradeIT.java` | Conflicto de contenido: ambos lados extienden las listas de versiones |
| `docs/contracts/llm-service.openapi.yaml` | Conflicto de contenido: develop ya está en 4.38.0 (AsyncAPI 9.21.0) |
| `it/EconomicLedgerIT.java` | Se mergea sola, pero develop cambió el alcance por organización (`2deac9f07`); hay que correr el IT |
| `docs/registro/README.md` | Se mergea sola (filas nuevas en ambos lados) |

El `main` del árbol mergeado simulado compila (`mvnw -pl app -am compile`, exit 0): los 108
commits no rompen la compilación de producción. Los tests no se compilaron porque los dos
conflictos están sin resolver.

Estrategia recomendada para la persona que publique, una vez autorizada la renumeración:

1. `git merge origin/develop` en esta rama (sin rebase: conserva los commits ya revisables).
2. Renumerar nuestras migraciones a **V200–V204** (`git mv`, contenido sin cambios). Nunca se
   aplicaron fuera de Testcontainers; la V199 de develop ya puede estar aplicada en servidores.
3. `GatewayEconomicUpgradeIT`: listas con `199` de develop más `200`–`204`, `current` = `204`.
4. OpenAPI: tomar el `main` de develop (4.38.0), reaplicar nuestros cambios y subir a **4.39.0**.
5. Repetir el gate integral completo (`verify -Dintegration=true`).

Publicar la Draft PR **sin sincronizar** es posible para revisión temprana, pero no se puede
mergear así: con develop mergeado, Flyway encuentra la versión duplicada. Además,
`.github/workflows/verify.yml` solo corre en PRs hacia `main`, así que una PR hacia `develop` no
ejecuta el gate en CI. La evidencia es el gate local, y hay que repetirlo después de sincronizar.
Esa discrepancia de CI se reporta a su dueño y no se toca en esta rama.

### Sincronización ejecutada (autorizada por el usuario)

1. `87f96aa62 chore(credits): renumerar las migraciones de créditos a V200-V204`: los cinco
   `git mv` sin cambios de contenido, más `GatewayEconomicUpgradeIT` y los documentos vigentes. La
   primera prueba focalizada falló con `Found more than one migration with version 200`, porque
   `target/classes` conservaba los `.sql` con los nombres viejos. Con `clean` pasaron
   FlywaySchemaTest 5/5, V1IsolatedSchemaTest 1/1 y GatewayEconomicUpgradeIT 12/12.
2. `cb525ac5f Merge origin/develop` (`10def870…`, sin rebase). Resoluciones:
   - `GatewayEconomicUpgradeIT`: la V199 de develop seguida de V200–V204, `current` = 204.
   - OpenAPI: develop ya había usado 4.36.0–4.38.0 (otra 4.36.0 suya, de criterios de rúbrica),
     así que nuestros cambios son la **4.39.0**, con su entrada en el historial del `info`.
   - `docs/registro/README.md`: filas de ambos lados.
   - **Conflicto semántico** que Git no marcó. `OrganizationScopeContext` perdió el constructor
     con modo multi-org y ahora aplica siempre el aislamiento, equivalente al modo `"on"`. Se
     adaptaron `CreditFundingHttpTest` y `CreditProvenanceIT`. La compilación de tests falló antes
     de este ajuste.
   - **`EconomicLedgerIT`** se mergeó sola, pero dejó dos `insert` de `course_organizations`
     (uno de cada lado) y sus 74 casos fallaron con `DuplicateKeyException`. Queda una sola fila
     con la organización que develop ata al scope, y el corte a TRACKING usa esa misma.
     Revalidado 74/74.
3. Antes de commitear el merge, las suites de créditos pasaron con Checkstyle y PMD: HTTP,
   contrato, servicio, `CreditProvenanceIT` 65, `CourseBudgetControllerIT` 41,
   `AllocationReplayIsolationIT` 6 y `EconomicLedgerIT` 74.

### Gate integral sobre la rama sincronizada — aprobado

HEAD `cb525ac5f`. Script secuencial `credit-b9-gate5-*`:

| Gate | Resultado |
|---|---|
| `git diff --check` | exit 0 |
| `mvnw.cmd clean compile` | exit 0 |
| `mvnw.cmd verify -Dintegration=true` | exit 0, BUILD SUCCESS, 32:49 min |
| `mvnw.cmd jacoco:report` | exit 0 |

| Fase | Ejecutadas | Fallos | Errores | Skips |
|---|---:|---:|---:|---:|
| Providers (spi, fake, onnx-local) | 46 + 8 + 18 | 0 | 0 | 2 |
| `llm-service` Surefire | 9.621 | 0 | 0 | 10 |
| `llm-service` Failsafe | 1.922 | 0 | 0 | 2 |
| `lab-fake-gateway` / `llm-platform-fixtures` | 40 / 23 + 26 | 0 | 0 | 0 |

Incluye GatewayEconomicUpgradeIT 12, FlywaySchemaTest 5, V1IsolatedSchemaTest 1,
CreditProvenanceIT 65, EconomicLedgerIT 74, CourseBudgetControllerIT 41,
AllocationReplayIsolationIT 6 y CreditEconomyContractTest 3. Los skips son los mismos 14
condicionados. Checkstyle 0 violaciones (10 módulos), PMD sin fallos, snake-guard 0 y
`jacoco:check` aprobado. JaCoCo: BUNDLE **96,24 %** (274.213/284.913), `domain` 92,11 %,
`domain.rag` 98,39 %, `domain.ai.economy.credits` 98,68 %,
`adapter.out.persistence.economy.credits` 95,52 %.

Después del gate, `git fetch` confirmó que `origin/develop` sigue en `10def870…`: la rama está
0 commits detrás y 6 adelante. Después del gate solo se editó este documento.

## Verificación y continuación

Continuar por bloques sobre la rama `feature/g03-credit-economy`. No crear commits
sin pedido, push, PR ni despliegues. Mantener AGENTS.md/CLAUDE.md intactos.

Ejecutar tests focalizados durante desarrollo y, al finalizar el incremento completo,
`git diff --check`, `./mvnw clean compile`, `./mvnw verify`, `./mvnw jacoco:report`.
Conservar Checkstyle/PMD y todos los umbrales/exclusiones vigentes, incluido RAG 97%.
No declarar el backend terminado mientras falten los bloques o gates.
