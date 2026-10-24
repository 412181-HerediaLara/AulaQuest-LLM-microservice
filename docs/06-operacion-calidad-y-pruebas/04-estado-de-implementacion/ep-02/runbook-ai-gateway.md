# Runbook — AI Gateway (llm-service)

## Diagnóstico del cierre de robustez

Usar [matriz y escenarios F01–F29](robustez-flujos-gateway.md) y
[manejo de errores para consumidores](../../../../contracts/equipos/manejo-errores-ia.md).
Estas comprobaciones no autorizan cambios en servidores o bases reales.

| Síntoma | Comprobar antes de actuar | No hacer |
|---|---|---|
| Alumno sin Créditos o disponible visible cero | Cuenta/cohorte, inicialización, bolsa, reserva, precisión exacta, modo económico y costo de la solicitud | Convertir entero visible o tokens en autoridad de admisión; crear crédito sin bolsa |
| Profesor sin capacidad | Operación/pagador, autorización Courses, USER personal frente a etapas del sistema y cuota aplicable | Suponer wallet docente o cobrar al alumno de contexto |
| 503 del proveedor | Categoría, evidencia económica explícita, credencial/revisión y candidatos; rate limit distinto de fondos | Suspender todas las keys por 429, reabrir por healthcheck o pedir recarga estudiantil |
| Failover ausente | Cadena de cohorte, prioridad, capacidad, breaker, categoría elegible, precio/binding y reserva siguiente | Cambiar retries/timeouts o elegir modelos no autorizados |
| Todos los modelos caídos / local indisponible | Configuración, cargado local frente a transporte remoto, status y correlación | Considerar todo transporte local gratuito o esconder fallo en un 200 pedagógico |
| Precio faltante | Identificador, destino, vigencia y snapshot; fallback físico no habilita enforcement | Inventar precio cero o sustituir snapshot por tarifa actual |
| Reserva pendiente | Intentos AUTHORIZED/EXPOSED, evidencia, worker de recuperación y leases | Liberar por timeout sin probar falta de exposición o redispatch desde reporting |
| Posible cargo duplicado | Intento y revisión; varios despachos cobrables frente a replay; agregar entries sin multiplicarlas por joins | Borrar hechos o compensar sin identificar causa |
| Evaluación pendiente | Cola/lease, última causa, calibración, nota y outbox; COMPLETED no es pendiente | Robar lease activo o marcar éxito por ausencia de excepción |
| Material/reindex bloqueado | Generación/token, expiración, documento activo, modelo/contenido, outbox y Cursos | Liberar por id un claim ajeno o borrar staging de otra generación |
| Benchmark pendiente | Identidad, actor, huella y posible exposición previa | Reenviar con otra clave; pendiente no equivale a no ejecutado |
| Falla Kafka | Evento, source, request_id, grupo, marcador, estado durable y outbox/relay | Publicar otro resultado desde frontend o afirmar exactly-once de broker |
| Courses/Gateway sin autorización comprobable | Identidad, scope, delegación y sanitización del borde | Autorizar por rol/body o headers de cliente no confiable |

Diagnóstico mínimo seguro: correlación, dominio, operación/intento cuando consta, modelo y
deployment, credencial/revisión interna, categoría, duración, resultado, estado económico y
publicación. No incluir prompts, respuestas académicas, secretos, URLs privadas ni SQL con
valores. Los IDs no son etiquetas nuevas de métricas.

Un despliegue futuro autorizado debe aplicar primero la cadena Flyway integrada y actualizar
todos los escritores de claims. Código antiguo que finaliza por id impide acreditar fencing
multiinstancia. Verificar V184 en entorno de prueba; no usar repair/outOfOrder ni repetir
migraciones históricas. No activar enforcement como parte del merge.

## Cierre de integración 4.13.1: RAG, ONNX local y Tutor personal

Código reconciliado con develop `c3ccc049b`; no acredita despliegue. No cambiar .env ni activar
ENFORCE como parte de la publicación de esta rama. Todos los escritores deben estar
actualizados antes de una activación operativa autorizada.

1. Comprobar SHA candidato y cadena Flyway vigente. Las integraciones de #274 y #276
   incorporan V178 y V179–V180; este cierre económico no añade migraciones propias.
   No editar ni repetir SQL histórico.
2. RAG estudiantil: servicio configurado en llm.rag.trusted-service, scope
   llm.rag.required-scope y delegado explícito igual a learner_id. Courses debe acreditar
   estudiante activo de la cohorte; el cuerpo no acredita identidad. No usar workbench
   ni headers fabricados como evidencia de Gateway real. Conservar Idempotency-Key,
   X-Request-Id y traceparent; conversación y documentos deben pertenecer al contexto.
3. Mantener los flags OFF por defecto. Para una prueba económica autorizada, usar las
   precondiciones del modo individual existente: cohorte/corte prospectivo, observación,
   protección, recuperación, flujos explícitos y bindings verificados de cada etapa externa.
4. ONNX: comprobar motor realmente en proceso y modelo cargado. Solo ese runtime certifica
   costo externo cero; el registro físico sigue existiendo. Una tarifa ausente o un
   transporte remoto no conceden esta excepción. No crear una tarifa cero para sortearla.
5. Tutor personal: activación USER del docente conforme a #265. Clasificador y embeddings
   del sistema siguen bajo el saldo del alumno. La respuesta personal no exige precio
   financiero del sistema. Si falla o ya no está activada, el fallback del sistema debe
   autorizar capacidad y precio antes del despacho; puede responder 429/503 después
   de que clasificador/embeddings del sistema ya consumieron y liquidaron su costo.
   Ese rechazo no garantiza costo cero: no reenviar automáticamente ni cambiar la
   clave idempotente para reintentar. El intento personal sigue fuera del débito del alumno.
6. No sumar personal_keys, fondos declarados y saldo financiero. El tope personal observado
   no garantiza un límite duro con solicitudes concurrentes o costos NULL.
7. El chat docente permanece institucional: no debita la cuenta individual del alumno
   del body. Su gasto físico corresponde al curso/plataforma y se observa en los reportes;
   esta excepción no crea una liquidación ni una autoridad financiera COURSE nueva.

### Errores para consumidores (#7919 / contrato común #270)

Ejemplo de rechazo, sin Retry-After: HTTP 429, Content-Type application/problem+json.
Los UUID y la correlación son sintéticos; timestamp/request_id reflejan la petición real.

```json
{
  "type": "urn:tpi:llm:problem:ai-balance-exhausted",
  "title": "Operación económica de IA no disponible",
  "status": 429,
  "detail": "No se autorizó una nueva operación de IA",
  "instance": "/api/llm/rag/chat",
  "error": "ai_balance_exhausted",
  "code": "LLM_AI_BALANCE_EXHAUSTED",
  "params": {},
  "errors": [],
  "timestamp": "2026-10-22T20:00:00Z",
  "request_id": "synthetic-rag-request"
}
```

| HTTP | error legado | code común | Acción del consumidor |
|---|---|---|---|
| 429 | ai_balance_exhausted | LLM_AI_BALANCE_EXHAUSTED | Mostrar insuficiencia; recarga autorizada. No reenviar automáticamente ni interpretarlo como rate limit. |
| 503 | ai_pricing_unavailable | LLM_AI_PRICING_UNAVAILABLE | Revisar destino, binding, precio y cotas. No cambiar a un modelo arbitrario o asumir costo cero. |
| 409 | operation_unavailable | LLM_OPERATION_UNAVAILABLE | No repetir un despacho incierto; conservar identidad y diagnosticar el estado. |
| 503 | dependency_unavailable | SERVICE_UNAVAILABLE | Dependencia indispensable indisponible; no afirmar que hubo cargo o que el proveedor fue invocado. |

Las otras respuestas conservan el catálogo actual: 401/403 de identidad/permiso,
422 por replay funcional con otro payload, y 200 con abstención pedagógica cuando
corresponda. La insuficiencia financiera nunca se oculta dentro de ese 200.
Un replay económico devuelve el mismo rechazo sin otro envío ni nuevo débito.

Ejemplos adicionales del mismo contrato, sin convertirlos en respuesta pedagógica:

```json
{
  "type": "urn:tpi:llm:problem:ai-pricing-unavailable",
  "title": "Operación económica de IA no disponible",
  "status": 503,
  "detail": "No se autorizó una nueva operación de IA",
  "instance": "/api/llm/rag/chat",
  "error": "ai_pricing_unavailable",
  "code": "LLM_AI_PRICING_UNAVAILABLE",
  "params": {},
  "errors": [],
  "timestamp": "2026-10-22T20:00:00Z",
  "request_id": "synthetic-rag-request"
}
```

```json
{
  "type": "urn:tpi:llm:problem:operation-unavailable",
  "title": "Operación económica de IA no disponible",
  "status": 409,
  "detail": "No se autorizó una nueva operación de IA",
  "instance": "/api/llm/rag/chat",
  "error": "operation_unavailable",
  "code": "LLM_OPERATION_UNAVAILABLE",
  "params": {},
  "errors": [],
  "timestamp": "2026-10-22T20:00:00Z",
  "request_id": "synthetic-rag-request"
}
```

### Validación integrada pendiente

- Identidad M2M real, sanitización de headers y Courses, sin secretos en evidencia.
- Alumno propio/ajeno, docente propio y acceso humano estudiantil rechazado.
- Embedding local + generación externa; proveedor sin precio continúa bloqueado.
- USER personal exitosa/fallida, fallback asequible/no asequible y replay.
- Consumidores conservan error y code del contrato común; aceptación no presupuesta.

#10366 registra una regularización histórica del servidor, y documentos antiguos
advierten otra cadena. Pedir al responsable evidencia actual de SHA e historial
validado de la versión candidata; no repetir regularizaciones ni usar repair.

## Vista individual de consumo: acuerdo TPI para integración/demo

Actualización 2026-10-19: el equipo LLM acordó la vista ADMIN con datos sintéticos en un
entorno de prueba. No constituye aprobación institucional para datos reales ni autorización
operativa para desplegar. La [decisión e historial del flag](../../../registro/2026-10-10-decision-vista-por-usuario-consumo-ia.md)
y el [procedimiento canónico de habilitación/desactivación](../../../contracts/equipos/tema-12-consumo-ia-pantallas.md#107-vista-por-usuario-integracióndemo-del-tpi)
definen alcance, configuración persistente y casos E2E. El default global sigue OFF.
`LLM_CONSUMPTION_USER_VIEW_ENABLED=true` se aplica al iniciar/recrear el contenedor por
un operador autorizado. Se conservan ADMIN y auditoría obligatoria; no habilita cobros.

Verificación focal histórica de `49acd5da0`, del 2026-10-19, sobre base develop
`58714beccc6d36d4a1b9564f939ab5eca33cd95e`:

| Control focal existente | Resultado |
|---|---|
| UserConsumptionServiceTest | 6/6 PASS: OFF 404, auditoría anterior a la lectura, fallo de auditoría sin datos |
| UserConsumptionControllerIT | 13/13 PASS: filtros, paginación, contrato, no ADMIN rechazado; test de auditoría ampliado a ADMIN humano/M2M con actor y trazabilidad |
| GatewayIdentityRealHttpIT#userReportRemainsHiddenWithTheProductionPrivacyDefault | 1/1 PASS: solicitud ADMIN válida, flag OFF, 404 sobre HTTP real |
| git diff --check y enlaces locales nuevos | PASS |

No se duplicaron suites ni se modificó código productivo, configuración, seguridad u OpenAPI
(API 3.21.0). El perfil test habilita la vista solo en su fixture; no cambia el default global.
El primer intento aprobó las seis unitarias, pero Docker local estaba apagado: un caso HTTP
omitido y los IT de controlador no pudieron inicializarse. Tras iniciar el runtime local se
repitieron solo los IT: BUILD SUCCESS en 4 min 01 s, 14/14, cero fallos/errores/omisiones.
No se excluyó ningún caso para pasar ni se ejecutó el compose del proyecto/servidor.
La validación es local/efímera; el E2E real y la activación del entorno siguen NO EJECUTADOS.

Comando focal reproducible desde la raíz, con Docker local disponible (Java 21):

```powershell
.\mvnw.cmd -B -pl app -am test-compile surefire:test failsafe:integration-test failsafe:verify '-Dtest=UserConsumptionServiceTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dit.test=UserConsumptionControllerIT,GatewayIdentityRealHttpIT#userReportRemainsHiddenWithTheProductionPrivacyDefault' '-Dfailsafe.failIfNoSpecifiedTests=false'
```

En ese corte no se ejecutó verify integral, Checkstyle/PMD global ni reporte completo de cobertura.
La revisión de PR #237 aclaró que AGENTS §6.D exige el gate incluso con este alcance documental/
de tests: la selección focal no fue una excepción aceptada ni habilita declarar listo el merge.
Se conserva como evidencia histórica; el gate de cierre se registra debajo con su HEAD propio.
Ningún resultado local acredita por sí mismo el servidor desplegado o la E2E real.

La conformidad técnica final de Back Office y las ocho operaciones están en el
[checklist operativo canónico](../../../contracts/equipos/tema-12-consumo-ia-pantallas.md#101-precondiciones-y-responsabilidades).
La compatibilidad FE informada no sustituye comprobar SHA/imagen, Flyway, Gateway/Nginx,
ADMIN/auditoría y flag global del entorno candidato, que puede ser posterior a esta rama.

### Gate de cierre de PR #237 — 2026-10-19

PR #237 comprobada OPEN, no Draft, sobre `49acd5da0` antes de las correcciones. Se conserva
su rama `feature/s03/llm-s03-h9844-decision-vista-usuarios-demo` y su worktree aislado.
Base develop: `58714beccc6d36d4a1b9564f939ab5eca33cd95e`. Correcciones locales trazables:
`d20cd3fd1` (fuente/alcance de decisión y comentario de identidad) y `890909704`
(conformidad final y checklist). Sin cambios productivos, contratos, reglas ni defaults.

**Gate integral APROBADO sobre `89090970426718082a6098d8d5fc61a9f3b882cb`, árbol limpio.**
El commit posterior incorpora únicamente esta evidencia documental, sin cambios Java ni merge
de develop posterior al gate. El resultado focal histórico no se utiliza como sustituto.

| Comando desde la raíz | Resultado |
|---|---|
| git diff --check | PASS; repetido al cerrar |
| .\mvnw.cmd -B clean compile | BUILD SUCCESS, 10 módulos, 1 min 05 s |
| .\mvnw.cmd -B clean verify '-Dintegration=true' | BUILD SUCCESS, 10 módulos, 36 min 37 s; fin 01:37:06 ART |
| Checkstyle / PMD del ciclo oficial | PASS; cero violaciones Checkstyle; reglas y exclusiones intactas |
| .\mvnw.cmd -B jacoco:report | BUILD SUCCESS, 18.500 s |
| .\mvnw.cmd -B -pl app jacoco:check@check | BUILD SUCCESS, 7.520 s; mínimo vigente 90 % de instrucciones satisfecho |
| Instrucciones app | 179791 / 188237 = **95.513103 %** |
| Líneas app | 34570 / 36214 = **95.460319 %** |
| Ramas app | 11486 / 13591 = **84.511809 %**; no confundir con el umbral de instrucciones |

Recuento XML de **todos los módulos del pom**, incluidos labs/infra/fake-gateway y
labs/infra/platform-fixtures: **6575 unitarias + 1263 IT**, cero fallos/errores.
Son 7838 casos reportados, **7824 ejecutados y 14 omitidos** (11 unitarios, 3 IT).
App: 6470 unitarios/1237 IT; provider-fake 26 unitarios; provider-onnx-local 16 unitarios;
fake-gateway 40 unitarios; platform-fixtures 23 unitarios/26 IT. No hay filtros de selección
en el gate integral. No se agregó ni modificó ninguna exclusión o anotación Disabled.

| Omisión existente | Casos | Motivo comprobado |
|---|---|---|
| RagAlertsPromtoolTest.alertRulesFireForANewFailureCodeAndForAMissingResult | 1 unitario | El bash utilizado no ve promtool ni Docker; salida 77, no se declara prueba real aprobada |
| ModerationCorpusGateTest.providerMeetsTheGoldenSetTargets [1]/[2] | 2 unitarios | Sin respuestas grabadas de los proveedores |
| ModerationCorpusReportTest.writesThePerProviderReportFromTheRecordedAnswers | 1 unitario | Sin respuestas grabadas |
| ModerationProviderRecorderTest.recordSafeguard / recordOmni | 2 unitarios | Variables de claves de prueba ausentes; no se solicitan secretos |
| ModerationReplayGeneratorTest.generate | 1 unitario | MODERATION_REPLAY_GENERATE ausente |
| ModerationSeverityCalibrationGateTest.configuredSeverityIsTheCalibratedOne [1]/[2] | 2 unitarios | Sin respuestas grabadas |
| OnnxTextEmbedderRealModelTest.aThreadCapDoesNotChangeTheVectors / producesSemanticallyUsefulVectorsOf768Dimensions | 2 unitarios | LLM_ONNX_LOCAL_MODEL_PATH ausente |
| RagQualityCalibrationIT.calibratesTheAbstentionThreshold / writesTheReportOfTheLastRun | 2 IT | LLM_ONNX_LOCAL_MODEL_PATH ausente |
| VersionedSkillRepositoryIT.removeFavoriteDeletesApiCreatedFavoriteWithHistory | 1 IT | Disabled ya presente en develop por bug de FK ON DELETE RESTRICT del historial V104; no es una omisión de entorno ni se corrige en este alcance |

Las suites pertinentes quedaron aprobadas dentro del gate: UserConsumptionServiceTest 6/6,
UserConsumptionControllerIT 13/13 y GatewayIdentityRealHttpIT 18/18, sin omisiones. Se preserva
la evidencia de auditoría ADMIN humano/M2M, actor_user_id, request_id y traceparent.
actor_service es VARCHAR(120) (V1); AuditRepository almacena CallerIdentity.serviceId y
CallerIdentity.ofUser utiliza el UUID humano como string. El comentario del IT explica esa
semántica histórica sin renombrar columnas ni debilitar aserciones.

Flyway/PostgreSQL: esquema limpio con 131 migraciones hasta V161 y upgrades históricos
aprobados. No se editaron migraciones ni se operó una base persistente. V161 es el final
observado en esta rama, no un requisito de versión impuesto al servidor: comparar siempre
el historial con las migraciones de la imagen candidata real.

El ancla §10.7 se comprobó en el HTML renderizado por GitHub (Contents API, media type html,
archivo de integración en `49acd5da09f68121d5b58190f0803336871fe65c`): existe exactamente
id `user-content-107-vista-por-usuario-integracióndemo-del-tpi` con su href nativo
`#107-vista-por-usuario-integracióndemo-del-tpi`. El encabezado no cambió; se conserva el enlace.

Logs locales `review237-{compile,verify,jacoco-report,jacoco-check}.log` en el directorio
padre administrativo del worktree, fuera del contenido versionado. Java 21.0.9, Windows y
Docker 29.7.2; PostgreSQL/Kafka efímeros. No se ejecutó el generador Javadoc ni E2E real.

**Bloqueo remoto externo observado:** el check check-pr-naming-convention del run
39195767336 no llegó a iniciar (cero steps): la anotación de GitHub informa pagos recientes
fallidos/límite de gasto de la cuenta. La rama y destino cumplen el regex versionado; no es
un fallo de nombre ni se cambian reglas para eludirlo. El responsable de la cuenta debe
resolverlo y reintentar el job; el gate local no sobreescribe checks ni protecciones remotos.
La PR mantiene REVIEW_REQUIRED. Publicación manual de los commits y revisión/CI siguen
pendientes; no hubo push, merge, cambios en Taiga, .env, credenciales ni servidores.

## Cierre económico Sprint 3: operación desactivada

- Defaults: observation-enabled=false, charging-enabled=false, enabled-functions vacío
  bajo llm.gateway.economy. No hay políticas comerciales ni tarifas productivas.
- No habilitar flags como procedimiento de prueba en un servidor compartido. Las pruebas
  de cobro usan políticas sintéticas y PostgreSQL efímero.
- El caller principal de Tutor transmite su idempotencia original; no se cobra al clasificador
  ni al retrieval por compartir el turno. Replay no habilita otro despacho.
- HELD sin intento de autorización puede liberarse; EXPOSED exige evidencia y reconciliación.
  Una respuesta de commit perdida no demuestra rollback.
- AI_GATEWAY_NOT_DISPATCHED registra operación, intento técnico y señal segura, sin crear
  consumo físico. ProviderDispatchScope separa preparación de entrada al adapter; un fallo
  de Vault o timeout comprobado durante preparación no penaliza el breaker.
- El worker externo del streaming captura y restaura AiCallScope/MDC explícitamente.
- La protección administrativa del ledger usa el lock de cohorte existente y no cambia
  los DTO informativos. Fondos por key no son una reserva ni crédito autorizado.
- #206 está integrada desde develop 72c9ea364. Cada intento de Calibración, incluidos los
  retries 429 existentes, abre su sesión física; no otra cuota, presupuesto ni cargo lógico.
  La respuesta cruda conserva outcome UNKNOWN: no acredita validación académica. Los 429
  conservan FAILED cuando existe esa evidencia. Se respetan los tiempos y retries de Picco.
  El worker abre request_id=runId y una raíz W3C nueva por ejecución y restaura el MDC.
  Es correlación técnica, no la HTTP original (no persistida en la cola). No se inventa
  usuario; la cohorte viene de la ejecución y queda NULL cuando no existe.
- Riesgo heredado F5: el lease de la cuota de corrida (`90 s × casos + 60 s`) no incorpora
  los retries 429 de #206. Una corrida larga puede superar ese plazo y encontrar su hold
  EXPIRED al liquidar. Coordinar con Picco/F5; este cierre no modifica esa autoridad ni
  demuestra que el presupuesto operativo cubra todos los intentos físicos.
- V157 amplía correlación con el SQL idéntico al de V155. #210 ya integró V153–V154 y
  #209 integró V156: se debe acreditar la cadena conjunta, incluido V156→V157.
  No resolver el orden con outOfOrder/repair ni modificar una migración ya integrada.
  Las bases persistentes que aplicaron la V155 económica requieren inventario y plan propio.
  Las bases persistentes con numeraciones divergentes siguen
  bloqueadas: no repair, out-of-order, edición del historial ni despliegues desde esta tarea.

## Propósito, frontera y consumidores

El AI Gateway concentra la ejecución contra proveedores LLM: evita que cada flujo implemente por
su cuenta credenciales, timeout, presupuesto, circuit breaker, normalización y validación. El
selector no llama SDKs ni proveedores; el Gateway ejecuta **un candidato concreto** y devuelve un
outcome normalizado para que el selector decida `STOP` o `NEXT_CANDIDATE`.

```mermaid
flowchart TD
  T[Tutor] --> M[ModelInvocationService]
  R[RAG chat] --> M
  A[Menciones/agentes] --> M
  M -->|TUTOR| S[Selector: cadena A → B → C]
  S --> P[Política STOP / NEXT_CANDIDATE]
  P --> G[Gateway: budget, timeout, breaker]
  G --> PR[Provider]
  E[EVALUATOR] -->|deployment único; sin failover| G
  G -. estado local .-> B[Breaker y recovery]
  S -. evento cerrado .-> O[Auditoría durable y métricas]
```

`TutorInteractionService`, `RagChatService` y `AgentMentionService` invocan
`ModelFunction.TUTOR`; por ello comparten la cadena TUTOR y su deadline de modelo. RAG y menciones
no son candidatos independientes: llegan al mismo selector cuando usan esa función. EVALUATOR no
entra a la cadena y conserva su ejecución legacy de un deployment.

## Administración y configuración

`ModelInvocationService` carga la configuración por operación. Para las funciones generales,
`function_model_config` identifica el deployment principal. Para TUTOR, el principal (prioridad 0)
y hasta dos respaldos (prioridades 1 y 2) forman una cadena persistida y ordenada en
`function_model_config` y `function_model_backups`.

La cadena se consulta o reemplaza de forma administrativa con
`GET`/`PUT /api/llm/model-assignments/TUTOR/candidates`; no requiere restart. Al actualizarla se
validan deployments únicos, habilitados, con credencial activa, provider instalado y providers
distintos. Antes de cada inferencia se revalida el estado vivo: un deployment o credencial que dejó
de ser elegible se marca `SKIPPED` y no se invoca. El detalle de rutas y autorización está en
[model-deployments](model-deployments.md).

La política general se configura con `llm.gateway.resilience.*` (`max-attempts`, `backoff-ms`,
`breaker-min-calls`, `breaker-failure-rate`, `breaker-open-wait-s`) y los límites exclusivos TUTOR
con `llm.gateway.tutor.max-candidates` y `max-attempts`. El catálogo de adapters proviene de
`ProviderRegistry`, no de una lista fija en el controlador.

## Normalización y política de avance

Cada adapter transforma excepciones tipadas de provider/SDK a `ProviderFailureCategory`; el SPI no
decide routing. `GatewayFailureSignal` agrega señales propias (breaker, budget, schema, timeout o
deadline) sin inspeccionar mensajes arbitrarios. Finalmente `InvocationFailurePolicy` aplica la
matriz exclusiva de TUTOR:

| Hecho normalizado | Acción TUTOR | Efecto sobre breaker |
|---|---|---|
| `TIMEOUT`, `TRANSPORT_FAILURE`, `PROVIDER_FAILURE` o timeout de intento | `NEXT_CANDIDATE` mientras quede plazo/intento | fallo de disponibilidad |
| `INVALID_CONFIGURATION`, `RESOURCE_NOT_FOUND`, `CAPACITY_LIMITED` | `NEXT_CANDIDATE` | no altera disponibilidad |
| `ACCESS_DENIED` | `NEXT_CANDIDATE` solo con provider y credencial independientes | no altera disponibilidad |
| Rechazo del breaker | `NEXT_CANDIDATE`, sin request física | no altera disponibilidad |
| `INVALID_RESPONSE` (schema) | `STOP` | respuesta del provider, no caída |
| `INVALID_REQUEST`, `UNKNOWN`, budget, guardarraíl, cancelación, límite de intentos o deadline global | `STOP` | no altera disponibilidad salvo que el intento ya hubiera respondido |

`RETRY_SAME` existe como extensión futura pero la matriz productiva actual no lo emite. En
particular, 429 queda como `CAPACITY_LIMITED`: no abre el breaker ni instala un cooldown. Esto evita
declarar caído a un provider con una señal que no distingue cuota de rate limit temporal.

## Ver consumo
- `GET {private-path}/admin/gateway/usage` — resumen por función y estado del presupuesto.
- `GET {private-path}/admin/gateway/calls?limit=50` — últimas llamadas (sin contenido).
- Métricas: `llm.gateway.calls{function,outcome}`, `llm.gateway.latency{function}`, `llm.gateway.cost.usd{function,provider,model}`, `llm.gateway.tokens{function,provider,model,direction}`.
- Los datos viven en memoria: se pierden al reiniciar.

## Qué hacer si…
| Síntoma | Causa | Acción |
|---|---|---|
| `429 budget_exceeded` | La función agotó su presupuesto diario | Se resetea a las 00:00 UTC. Para subirlo hoy, cambiar el límite en `GatewayBudget` (hoy hardcodeado) y redesplegar |
| `503 provider_unavailable` | Breaker abierto: el proveedor falló ≥50 % en las últimas llamadas | Se reintenta solo a los 30 s. Si es urgente, reasignar la función a otro proveedor con `PUT model-assignments` |
| Logs `ALERTA proveedor X breaker ... OPEN` | Idem | Revisar estado, credencial activa y cuota del provider afectado |
| Muchos `TIMEOUT` en `/calls` | Proveedor lento | Subir `llm.tutor.invocation-timeout-ms` o cambiar de modelo |
| `INVALID_RESPONSE` | El modelo no cumple el formato | No se reintenta; revisar el prompt o cambiar de modelo |

## Perfil TUTOR — selector, normalización y recuperación (#4937 / #4938 / #4920 / #4923)

Este perfil aplica a Tutor, generación de RAG chat y menciones/agentes cuando usan
`ModelFunction.TUTOR`. EVALUATOR y los demás consumidores conservan el perfil legacy.
La clasificación del SPI describe el fallo; `InvocationFailurePolicy` decide su tratamiento.
La cadena administrativa de TUTOR se carga una vez por operación y se recorre en su orden
canónico A→B→C: el principal conserva siempre prioridad 0 y los respaldos sus prioridades
administrativas. Una contingencia no cambia prioridades, asignaciones ni estado en base de datos;
el selector no convierte un respaldo en principal.

### Disponibilidad y circuit breaker

El perfil TUTOR cambia deliberadamente qué fallos contabiliza en el breaker existente:

| Señal | Decisión | Efecto sobre el permiso adquirido |
|---|---|---|
| Timeout, fallo de transporte tipado o `PROVIDER_FAILURE` | `NEXT_CANDIDATE` | Registra fallo de disponibilidad |
| `INVALID_CONFIGURATION`, `RESOURCE_NOT_FOUND`, `CAPACITY_LIMITED` | `NEXT_CANDIDATE` | Libera sin registrar fallo ni éxito |
| `ACCESS_DENIED` | `NEXT_CANDIDATE`, solo con acceso independiente | Libera sin registrar fallo ni éxito |
| `INVALID_REQUEST`, `UNKNOWN` | `STOP` | Libera sin registrar fallo ni éxito |
| Respuesta inválida según el schema | `STOP` | Registra que el provider respondió |

Budget agotado impide adquirir permiso. Si el breaker rechaza permiso, la política produce
`NEXT_CANDIDATE` sin invocar al provider ni consumir un intento Gateway. Cada permiso adquirido se finaliza una sola vez.
Budget, schema y cancelación no pueden evadirse cambiando de modelo.

### Recuperación natural del principal

El breaker existente es la única señal de disponibilidad: no hay health polling, scheduler,
request sintética ni estado de recuperación persistido. Mientras A está `OPEN`, una operación real
lo rechaza rápido y el selector considera B según `NEXT_CANDIDATE`. Al terminar
`breaker-open-wait-s`, la siguiente operación real que llegue a A adquiere el único permiso
`HALF_OPEN`: es la probe. Si A responde, el breaker vuelve a `CLOSED`; como A nunca perdió
prioridad 0, las operaciones posteriores vuelven a elegirlo primero. Si esa probe falla, el breaker
vuelve a `OPEN` y esa misma operación puede continuar con B si conserva policy, plazo e intentos.
No existe sondeo infinito.

La conmutación y recuperación del principal solo aplican a TUTOR. EVALUATOR conserva un único
deployment y no hace failover ni recovery entre deployments. El límite de una sola sonda
`HALF_OPEN` pertenece al breaker de esa credencial y también ordena las llamadas legacy que usan
ese breaker; si una sonda no finaliza, el breaker vuelve a `OPEN` al vencer la misma ventana de
recuperación.

### Granularidad y réplicas

El breaker está indexado por credencial (HU 10086): su clave es `providerKey:credentialId`
(`GatewayExecutor.Target.breakerKey`). Solo una llamada sin credencial conocida usa un breaker por
`providerKey`. Dos deployments de la misma credencial comparten breaker; dos credenciales del mismo
provider tienen breakers independientes.

La configuración administrativa TUTOR exige **credenciales distintas** entre principal y respaldos
(`ModelAssignmentService`, ADR-027: proveedor = credencial). Dos cuentas del mismo provider, por
ejemplo dos cuentas de Groq, son candidatos válidos y sirven de respaldo ante un límite de
capacidad por cuenta (`CAPACITY_LIMITED`). Ante una caída general del provider las dos fallan, así
que para ese caso el respaldo útil es otro provider. El mensaje de error de esa validación todavía
dice «providers distintos», pero lo que compara es la credencial.

El estado es in-memory y local a cada `GatewayExecutor`/réplica. Con tres réplicas, una puede tener
A `OPEN` mientras otra conserva A `CLOSED`; por eso failover y recovery pueden verse en momentos
distintos según la réplica que atienda la request. Esta falta de coordinación distribuida (sin Redis,
BD, Kafka ni sincronización) está aceptada para Sprint 2.

`CAPACITY_LIMITED` (por ejemplo, HTTP 429) no distingue cuota agotada de rate limit temporal.
No abre este breaker de disponibilidad ni implementa cooldown: operaciones posteriores pueden
volver a invocar al provider. Una política de capacidad requiere un diseño separado; no se
atribuye una caída general a esa señal. `UNKNOWN` tampoco aporta evidencia suficiente de caída:
una `IOException` genérica permanece desconocida si no hay otra causa estructurada reconocible.
No se inspeccionan mensajes para adivinar transporte ni causas específicas de 401/403/404.

### Contratos del selector y límite global

- `RETRY_SAME` está reservado para perfiles futuros; TUTOR nunca lo produce y sigue con `retry=false`.
- La administración persiste para TUTOR un principal y hasta dos respaldos, ordenados y de credenciales distintas.
- `Access` y `Decision.allowsNext` gobiernan el selector productivo. `ACCESS_DENIED` produce
  `INDEPENDENT_ACCESS`: exige provider distinto y referencias de credencial distintas/no nulas.
- `DEADLINE_EXHAUSTED` indica que terminó el plazo monotónico de la operación TUTOR.
  El plazo actual es 2500 ms totales, sin reservar tiempo para respaldos.
- `GUARDRAIL` expresa que nunca debe evadirse un guardarraíl; su tratamiento actual no cambia y
  no se agregó un productor nuevo de esa señal.

Las invocaciones TUTOR desactivan los retries internos de LangChain4j con `maxRetries(0)`; el
Gateway conserva la autoridad sobre los intentos y el backoff dentro del deadline. EVALUATOR y
los perfiles legacy conservan el default SDK. La cadena administrativa sí es persistente; lo que
no se persiste es el estado temporal del breaker ni un cambio de prioridad por contingencia. La
auditoría de cada recorrido cerrado es durable de mejor esfuerzo y no cambia contratos públicos.

## Política del límite total TUTOR (US #4922 / #4939)

Una operación de invocación `ModelFunction.TUTOR` dispone de un único plazo de **2500 ms** por
defecto, tomado de `llm.tutor.invocation-timeout-ms`. Comienza al entrar en
`ModelInvocationService.invoke`, antes de resolver configuración o deployment, y no se reinicia
al reintentar ni al pasar a otro candidato. No incluye la preparación previa del flujo HTTP de
Tutor, RAG o menciones. El reloj es monotónico y cada intento recibe como máximo el tiempo
positivo restante; no se reserva una fracción para respaldos.

La operación admite hasta **3 candidatos examinados** y **3 intentos Gateway** totales, configurables
solo para TUTOR. Examinar incluye un candidato inelegible o rechazado por breaker; ninguno de ellos
consume intento de inferencia. Un intento comienza al despachar el callback del provider después de
los controles de presupuesto y breaker. Una request física del SDK es distinta: puede no ocurrir
si falla una validación previa. En TUTOR, el SDK no debe repetirla internamente.

No se inicia otro intento cuando se agotan plazo, intentos, candidatos o presupuesto de función,
o cuando se interrumpe la operación. Basta que el timeout restante sea positivo y representable
en milisegundos; no hay mínimo arbitrario de 100 ms. Un backoff futuro de `RETRY_SAME` debe caber
completo en el saldo antes de esperar y volver a comprobar el plazo después. La matriz TUTOR
actual nunca emite `RETRY_SAME`: no se activan retries Gateway por esta política. EVALUATOR y los
perfiles legacy mantienen sus límites y retries actuales.

El selector productivo comparte un contexto por operación y recorre deployments A→B→C. Los topes
de tres candidatos y tres intentos son límites efectivos del recorrido, no una persistencia ni una
segunda política de salud.

Si el provider responde después de vencer el plazo global, el Gateway devuelve timeout para
respetar el límite de la operación. Conserva los tokens y el costo observados, y cuenta la
respuesta como disponibilidad del provider. Un fallo de acceso u otro error estructurado que
llegue al final del plazo mantiene su clasificación original; solo una señal comprobada de
deadline o un timeout del intento al agotar el saldo se clasifica como `DEADLINE_EXHAUSTED`.
Un timeout configurado menor a un milisegundo se rechaza porque el SDK requiere un valor
positivo representable. Si vence el plazo mientras se resuelve la configuración, se registra
`TIMEOUT` con cero intentos y sin request física.

### Frontera de adapters

Los tres adapters reales mantienen su mapping de excepciones LangChain4j dentro de cada módulo.
La duplicación pequeña de `sdkSignal` es intencional por ahora: moverla al SPI lo acoplaría al SDK;
compartirla correctamente requeriría evaluar un módulo de soporte separado. El SPI y application
siguen sin depender de excepciones concretas del SDK. Los tests de normalización cubren cada adapter.

### Cobertura preparatoria de #4942

`TutorDeadlineCandidatesTest` comparte un contexto monotónico entre candidatos A/B/C simulados.
Comprueba el tiempo restante que recibe B, el corte antes de B al vencer el plazo, el límite de
tres candidatos y de tres intentos Gateway, rechazos del breaker sin intento de inferencia,
budget, retry/backoff sintético y cancelación. `ModelInvocationFailoverSelectorTest` cubre el
recorrido productivo y `ModelInvocationRecoverySelectorTest` controla determinísticamente la
transición existente a `HALF_OPEN` para cubrir OPEN→probe→CLOSED y probe fallida→OPEN sin sleeps.
Los tests de los tres adapters
comprueban `maxRetries(0)` para TUTOR y el default SDK para las invocaciones legacy.

## Auditoría, métricas y datos protegidos

Al finalizar una operación TUTOR, `RoutingAuditTrail` conserva los candidatos examinados en orden
con `SUCCESS`, `FAILED` o `SKIPPED`, el outcome final (`SUCCESS`, `EXHAUSTED` o `STOPPED`), duración
y, cuando corresponde, señal/categoría/decisión normalizadas. `RoutingObservability` registra las
métricas agregadas y despacha el evento `gateway.routing.completed` a `llm.audit_events` mediante
`JdbcRoutingAuditAdapter`.

La escritura durable es asíncrona, acotada y **fail-open**: no bloquea ni cambia la respuesta de
TUTOR, y una saturación o error de auditoría se registra de manera sanitizada. La trazabilidad no
debe consumir el presupuesto temporal de la interacción del alumno. Un proceso que termina antes
de completar la tarea puede perder ese evento. La auditoría se emite cuando existe identidad
delegada; conserva request id y traceparent válidos si están disponibles, sin fabricar correlación.

Las métricas de routing son `llm.gateway.routing.failovers`,
`llm.gateway.routing.exhaustions`, `llm.gateway.routing.results` y
`llm.gateway.routing.duration`. Sus tags usan vocabulario cerrado: función, outcome, posición final
(`primary`, `backup` o `none`) y recuperación. No incluyen UUID de deployment, request id, actor,
modelo, prompt ni respuesta para evitar alta cardinalidad y exposición de datos.

Ni el evento durable ni las métricas registran prompt, respuesta, credenciales, API keys, headers
completos ni mensajes arbitrarios de excepción. El detalle durable contiene solamente referencias
de deployment, provider/modelo, prioridades, duración, resultado y hechos normalizados.

## Decisiones y límites conocidos

| Decisión | Motivo materializado |
|---|---|
| EVALUATOR no hace failover | D-88 protege la comparabilidad: los scores se producen con un único deployment; ante indisponibilidad se conserva el flujo diferido en lugar de cambiar modelo. |
| Breaker por credencial (HU 10086) | Una key rota o limitada no debe arrastrar a otra: por eso los respaldos TUTOR usan credenciales distintas. Ante una caída general del provider, el respaldo útil es otro provider. |
| El principal no se reemplaza en base | La contingencia es temporal: conserva la prioridad administrativa y evita que una falla efímera reconfigure el servicio. |
| Sin polling de recuperación | Una request real que obtiene el permiso `HALF_OPEN` funciona como probe; no se agregan tráfico, scheduler ni estado persistido. |
| Deadline global | Evita que timeout, failover y retries se acumulen como latencia ilimitada; el selector comparte un único presupuesto temporal. |
| Auditoría fail-open y fuera del camino crítico | La respuesta del alumno no depende de una escritura de observabilidad; la cola acotada evita crecimiento de hilos o conexiones. |

Limitaciones vigentes: el breaker es in-memory por proceso/réplica; no hay coordinación distribuida
entre réplicas. La auditoría durable no tiene endpoint HTTP de lectura específico. Las invocaciones
internas que no aportan actor delegado pueden producir métricas, pero no la auditoría correlacionada.
El presupuesto y la bitácora general de uso del Gateway siguen en memoria y se pierden al reiniciar;
son distintos de la auditoría durable del routing.

## Evidencia operativa

La matriz A directo, A→B, A→B→C, agotamiento, exclusión de EVALUATOR, deadline, clasificación,
breaker y recovery está reunida en [US #4925](us4925-failover-smoke.md). Ese documento contiene el
comando focalizado, el smoke local y la distinción entre evidencia determinista y proveedor real.


## Economía durable de Sprint 3 — operación desactivada

El [mapa arquitectónico](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
explica las capas y diagramas. [Economía durable](economia-durable.md) detalla invariantes y
[matriz de pruebas](economia-durable-pruebas.md) conserva los resultados por corte.
Este runbook no autoriza cambios en producción ni activación de flags.

### Configuración y alcance efectivo

| Propiedad / control | Estado y límite |
|---|---|
| llm.gateway.economy.observation-enabled | false por defecto; conecta escritura física síncrona en los recorridos cubiertos de GatewayExecutor |
| llm.gateway.economy.charging-enabled | false por defecto; exige observación, protección y una política preparada; sin resolver productivo el arranque falla |
| llm.gateway.economy.balance-protection-enabled | false por defecto; protege mínimos lógicos bajo la transacción administrativa, independiente de nuevas admisiones |
| llm.gateway.economy.recovery-enabled | false por defecto; agenda recuperación técnica, no conciliación monetaria ni reenvío; ON sin infraestructura @EnableScheduling rechaza arranque |
| llm.gateway.economy.recovery-batch-size / recovery-delay-ms | 100 / 30000 por defecto; lote 1–500, intervalo mínimo 1000 ms; inválidos rechazan arranque del worker |
| llm.gateway.economy.enabled-functions | Vacío por defecto; lista de ModelFunction explícita, no habilita otros consumidores por compartir función. TUTOR conecta solo su invocación principal |
| llm.gateway.resilience.* | Política legacy de intentos, backoff y breaker existente; no se cambia para habilitar economía |
| llm.gateway.tutor.max-candidates / max-attempts | Límites agregados TUTOR; deadline compartido por operación |
| Precio del intento observado | Solo snapshot explícito de AiModelPricePort; ausente conserva costo desconocido, sin precio monetario por defecto |
| Deadline del pendiente físico | Menor entre plazo restante y cinco minutos; sirve para clasificar incertidumbre, no para liberar saldo |
| Lease lógico | Orquestación: timeout positivo hasta 295 s + margen 5 s, sin truncar; también exige expiresAt real. Puerto canónico: máximo 300 s |
| Transacción económica | Comandos separados, query timeout de dos segundos; no garantiza límite total de conexión/commit |
| Recuperación / conciliación | Worker opt-in con dos fases SQL acotadas; sin endpoint/consola. Reconciliación monetaria sigue explícita y no automática |

Los flags son independientes de Vault y del presupuesto de #177. No activarlos para compensar
fallos de otros módulos. Sin observación continúa AiCallLogWriter con su cola legacy; con
observación el mismo intento se registra únicamente por PhysicalAttemptPort, conservando
buffer/métricas de diagnóstico. El registro físico no descuenta ai_provider_funds ni bolsa/alumno.

### Estados y errores que conviene distinguir

| Campo / señal | Interpretación |
|---|---|
| attempt_state=LEGACY | Registro del mecanismo previo; no tiene todas las garantías/metadatos económicos |
| AUTHORIZED | Intención durable confirmada antes del adapter; no prueba envío ni costo cero |
| OBSERVED | Existe evidencia; outcome y calidad todavía pueden ser UNKNOWN o TIMEOUT |
| attempt_state=UNKNOWN | Pendiente físico vencido recuperado conservadoramente; no reenviar |
| HELD | Reserva lógica sin autorización física; puede recuperarse al vencer |
| EXPOSED | Se autorizó un intento; retención no liberable automáticamente por TTL |
| CONFIRMED / RELEASED | Cargo lógico terminal / retención devuelta; no se reabren mediante UPDATE |
| IDEMPOTENCY_CONFLICT | La identidad se reutilizó con términos, cuenta, fingerprint o destino diferentes |
| STALE_CLAIM | Token/generación anteriores o lease vencido; el dueño anterior no puede confirmar |
| ATTEMPT_IN_FLIGHT / UNCERTAIN_RESULT | No hay otro permiso de despacho; consultar evidencia antes de decidir |
| MISSING_CONFIGURATION | Falta configuración/contexto explícitos; no inventar pagador, precio ni trazas |
| INSUFFICIENT_BALANCE | Capacidad lógica insuficiente para la reserva; ningún cargo nuevo |
| PERSISTENCE_UNAVAILABLE | Falló una frontera JDBC/commit; la incertidumbre depende de si hubo autorización/proveedor |

Estos motivos son internos; no constituyen un contrato HTTP nuevo. La autorización pública
continúa en los contratos y filtros existentes. Un request id económico admite hasta 200
caracteres desde V157 y traceparent hasta 255; faltantes, blancos o controles se rechazan.
No hay truncamiento silencioso de la identidad.

### Métricas disponibles

| Nombre Micrometer | Etiquetas / uso |
|---|---|
| llm.gateway.economy.authorization | result=NEW/REPLAY; true nuevo es el único permiso de despacho |
| llm.gateway.economy.persistence | result=OK/FAILED por frontera de persistencia |
| llm.gateway.economy.rejections | command=RESERVE/AUTHORIZE/PREPARE/CONFIRM y reason tipado |
| llm.gateway.economy.physical.observations | Primera observación por sesión, outcome y usage=REPORTED/ESTIMATED/UNKNOWN; refinamientos solo en SQL |
| llm.gateway.economy.physical.cost.quality | quality=REPORTED/ESTIMATED/UNKNOWN; etiqueta métrica de procedencia, distinta de cost_quality SQL |
| llm.gateway.economy.physical.calculated.usd | Suma diagnóstica de costos calculables observados; no libro contable |
| llm.gateway.economy.recovery.examined / recovery.failures | phase=PHYSICAL/LOGICAL; filas recuperadas físicas u operaciones examinadas lógicas / fallos por tick, no dinero liberado |
| llm.gateway.calls / latency / cost.usd / tokens | Diagnóstico legacy y su esquema de etiquetas existente; puede diferir del costo físico durable |

Las métricas se reinician con la JVM y no reconstruyen saldo ni prueban una liquidación única.
No llevan alumno, curso, request id, claves, prompts o respuestas como etiquetas económicas.
No se agregaron reglas de alerta Prometheus: una alarma operativa por persistencia fallida,
crecimiento de UNKNOWN o antigüedad de AUTHORIZED debe acordar umbral/ventana con Operación.
Las alarmas de breaker/presupuesto legacy siguen siendo logs existentes.

### Preparación y apagado seguro de una futura activación

No ejecutar estos cambios de configuración sin aprobación operativa/comercial. No existe tarifa
ni resolver productivo: con charging activo no se debe iniciar el servicio hasta registrarlo.
La validación estática comprueba flags, funciones conectadas y exactamente una declaración
supportedFunctions por función. No verifica aperturas o saldos de cada alumno: eso se valida
por solicitud, antes del despacho, junto con identidad, modo IA y términos explícitos.

Para detener nuevas admisiones, apagar charging, no la protección de compromisos. Mantener
balance-protection y, si fue aprobado, recovery mientras se resuelve el backlog. HELD vencido
puede liberarse; EXPOSED requiere evidencia y decisión de conciliación, nunca TTL ni replay.
El worker no depende de observación ni charging para recuperar backlog ya existente. Un fallo
en una fase se registra sin secreto y permite la otra; el próximo tick reintenta SQL, no IA.

Métricas y buffer se reinician con la JVM. La primera observación puede ser UNKNOWN y luego
refinarse en SQL: no comparar ese contador como factura final. Consultar ai_call_log y eventos
canónicos para auditoría; nunca sumar eventos a hechos físicos ni fondos históricos a fondos
por credencial. Reportes no descuentan saldos comerciales.

El servidor de Picco con V146–V149 históricas divergentes sigue sin compatibilidad acreditada.
LLM/operación deben aportar, por un canal seguro, versión desplegada e inventario de versiones,
nombres y checksums sin credenciales/datos personales. Comparar solo lectura con el historial
canónico y acordar un procedimiento de transición con responsables antes del despliegue.
No ejecutar repair, outOfOrder, renumeración de SQL aplicado ni edición de historial desde aquí.

### Investigar una operación incierta

Procedimiento de lectura para un entorno local o de integración **ya autorizado** y con
V146–V148 aplicadas. No se presume que esas tablas/versiones existan en producción.
V141/V142/V145 ya están integradas. #190 usa V146–V148 por decisión de coordinación;
#205 deberá adaptar su numeración. Antes de desplegar, verificar si la base persistente
aplicó versiones económicas anteriores; su estado sigue sin confirmarse.
El servidor persistente donde Picco ya aplicó V146–V149 de #205 queda bloqueado para
desplegar #190 hasta acordar compatibilidad. No se modifica ese servidor ni su historial.

1. Registrar request_id, gateway_operation_id y, si existe, economic_operation_id por el canal
   autorizado. Separar la identidad de la operación del id físico; varios intentos pueden ser
   failover legítimo. Restringir acceso a metadatos personales.
2. Comprobar integridad de esquema y hora/deadline del entorno. No usar repair, out-of-order ni
   modificar migraciones aplicadas. Una base persistente con versiones económicas anteriores
   (incluidas V142–V144) requiere un plan específico aprobado; no borrar datos.
3. Leer filas/evidencia del intento y transiciones, sin claim_token, secretos, referencias de
   Vault, prompts ni respuestas. Comparar destino real, secuencia, calidad y estado.
4. Distinguir preparación no confirmada, commit sin acknowledgement y fallo posterior al
   proveedor. Solo evidencia persistida permite resolver; una excepción no demuestra rollback.
5. Mantener la retención EXPOSED y no reenviar. Documentar qué evidencia falta y su dueño
   (Gateway, proveedor o integración). Preparar propuesta de reconciliación sin ejecutarla
   fuera del entorno autorizado.

Consulta agregada de lectura; no confundir costo desconocido con cero:

~~~sql
SELECT attempt_state, usage_quality, cost_quality, count(*) AS attempts,
       count(*) FILTER (WHERE cost_usd IS NULL) AS missing_cost,
       sum(cost_usd) AS known_cost_subtotal
FROM llm.ai_call_log
WHERE gateway_operation_id IS NOT NULL
GROUP BY attempt_state, usage_quality, cost_quality;
~~~

known_cost_subtotal es un subtotal conocido. Un resultado con missing_cost > 0 no representa
gasto total; tampoco lo representa convertir NULL a cero en una API de reporte.

Para una operación concreta, usar consultas parametrizadas en la herramienta autorizada:

~~~sql
SELECT id, gateway_operation_id, economic_operation_id, attempt_sequence,
       deployment_id, credential_id, credential_scope,
       attempt_state, outcome, usage_quality, cost_quality,
       input_tokens, output_tokens, cost_usd, price_source, price_effective_from,
       dispatch_deadline, observed_at
FROM llm.ai_call_log
WHERE gateway_operation_id = :operation_id
ORDER BY attempt_sequence;
~~~

El parámetro es un placeholder de la herramienta/JDBC, no una instrucción ejecutable tal cual
en cualquier cliente. La atribución GLOBAL/COURSE identifica la credencial comercial; no decide
quién paga lógicamente. No exportar ids de estudiantes o cursos sin necesidad/autorización.

### Detectar posibles duplicados

El índice único de operación/secuencia protege el hecho físico; un replay no autoriza red.
La siguiente consulta agregada debería devolver cero filas en un esquema válido:

~~~sql
SELECT gateway_operation_id, attempt_sequence, count(*) AS rows_per_attempt
FROM llm.ai_call_log
WHERE gateway_operation_id IS NOT NULL
GROUP BY gateway_operation_id, attempt_sequence
HAVING count(*) > 1;
~~~

Un A→B→C con secuencias distintas no es un duplicado. No sumar gateway_economic_events como
si fueran consumo: son transiciones de auditoría. La unicidad lógica se consulta por
(caller, operation, idempotency_key); confirmar repetido no crea otra operación.
Un índice correcto tampoco demuestra exactamente un envío HTTP si el SDK/proveedor reintenta.

### PostgreSQL caído y recuperación permitida

| Frontera del fallo | Conducta del mecanismo y acción |
|---|---|
| Resolver secreto/validar antes de prepare | No hay fila física ni entrada al adapter; derivar fallos Vault a Picco, sin modificar su implementación |
| Leer precio o preparar intento | Falla cerrada para observación protegida; no invoca proveedor ni usa la cola legacy como escape |
| Commit de prepare con respuesta perdida | Puede existir AUTHORIZED; no dar por hecho rollback ni volver a llamar al proveedor |
| Guardar evidencia después del proveedor | Puede quedar una intención sin evidencia; detener retries/failover económicos y conservar incertidumbre |
| Recuperar HELD vencido | EconomicLedgerPort.recover puede liberar solo lo que no tuvo autorización física |
| Recuperar AUTHORIZED vencido | recover/recoverPhysical lo marcan UNKNOWN conservando identidad; no reenvían |
| Confirmar con claim vencido | Rechazo STALE_CLAIM; la evidencia tardía puede guardarse pero no concede cargo |
| Conciliar saldo o precio | Requiere referencia explícita y política/autorización; no hacer UPDATE manual de estados |

Los puertos implementados son pending(limit), recover(limit), recoverPhysical(limit),
reconcile(operationId, generation, resolution, evidenceReference) y
reconcilePrice(PriceResolution). No exponerlos por HTTP como atajo de operación.
Una referencia debe describir evidencia verificable sin contener secretos ni contenido del alumno.
Repetir una reconciliación idéntica es idempotente; cambiar su significado debe rechazarse.

Antes de activar cobros falta acordar pagadores/tarifas y apertura por cohorte. El piso
administrativo lógico está protegido opt-in bajo el lock existente; no representa otra tarifa.
Antes de activar observación general falta acordar calidad/presentación de reportes F7 y
las limitaciones de causalidad HTTP de la cola de Calibración. La observación por intento de
Calibración no duplica su cuota; el streaming administrativo ya propaga contexto.
No modificar otros módulos para completar esos acuerdos desde esta PR.

### Gates y cierre de revisión

Relojes: sincronizar JVM y PostgreSQL. El guard local compara expiresAt con Instant.now y
puede rechazar anticipadamente si hay skew; la autoridad final de lease/fencing sigue en DB.
No corregirlo ampliando leases ni tolerando claims vencidos. El plazo de executeOperation
debe ser positivo y <=295 s (5 s adicionales de cierre); su Javadoc explicita el rechazo.
El constructor económico de tres argumentos está deprecado: usar el de cuatro argumentos
para declarar protección independientemente de charging.

Con recovery ON se comprueba al arrancar la presencia de ScheduledAnnotationBeanPostProcessor.
Si falta, corregir el ensamblado del contexto autorizado: no habilitar todos los schedulers
como atajo ni activar recuperación por defecto. Esta validación no garantiza disponibilidad
continua del executor, progreso SQL o permisos operativos: monitorear examined/failures y backlog.
LlmServiceApplication ya declara @EnableScheduling globalmente. Apagar
`llm.scheduling.enabled` afecta su configuración condicional, pero no elimina esa anotación
ni garantiza apagar todos los jobs. Este incremento no cambia los schedulers de otros módulos.

El snapshot course_ai_enabled se toma solo en el primer despacho. Ante replay de autorización
con otro modo IA se conserva el dato original (incluido NULL), se retorna no-fresh y no se
reenvía la llamada. Cambios de identidad, destino, credencial, precio o deadline donde aplica
siguen siendo conflicto. El filtro de consumo excluye false explícito, no un modo desconocido.

La [matriz](economia-durable-pruebas.md) indica el HEAD técnico, comandos y resultados finales,
con cortes históricos separados. El fallo de Promtool en Windows/WSL y cualquier omisión ONNX
se informan explícitamente; una ejecución manual del script no convierte verify en verde.
Los dumps de cierre se inspeccionan antes de atribuir causa; no se cambian pools o timeouts
ajenos para ocultarlos. El estado Draft permite revisión del incremento desactivado, no lo
convierte en una autorización de merge, despliegue o activación.
