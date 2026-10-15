# Runbook — AI Gateway (llm-service)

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
`HALF_OPEN` pertenece al breaker compartido por provider y también ordena las llamadas legacy de
ese provider; si una sonda no finaliza, el breaker vuelve a `OPEN` al vencer la misma ventana de
recuperación.

### Granularidad y réplicas

El breaker está indexado por `providerKey`, no por deployment. Dos deployments del mismo provider
comparten breaker dentro del mismo proceso, por lo que un provider `OPEN` afecta ambos y un respaldo
útil requiere otro provider. La configuración administrativa TUTOR exige providers distintos entre
principal y respaldos; esa validación se conserva y complementa esta granularidad técnica, no la
reemplaza.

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
- La administración persiste para TUTOR un principal y hasta dos respaldos, ordenados y de providers distintos.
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
| Breaker por provider | Un provider caído no debe arrastrar a otro; por ello los respaldos TUTOR deben usar providers distintos. |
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


## Incremento económico de Sprint 3 (rama de desarrollo)

El [núcleo económico durable](economia-durable.md) agrega infraestructura interna desactivada.
Su [evidencia y matriz](economia-durable-pruebas.md) distingue el PostgreSQL probado de las integraciones funcionales
pendientes. No es una instrucción de activación ni modifica la política productiva del runbook.

Diagnóstico de lectura en un entorno aislado que haya aplicado las migraciones económicas
locales de esta rama. Sus versiones V138/V139 colisionan ahora con #182 integrada y requieren
coordinación antes de aplicar en un entorno compartido. La V138 de Picco no crea estas tablas;
no se presumen presentes en producción:

~~~sql
SELECT state, count(*)
FROM llm.gateway_economic_operations
GROUP BY state;

SELECT attempt_state, usage_quality, cost_quality, count(*)
FROM llm.ai_call_log
WHERE gateway_operation_id IS NOT NULL
GROUP BY attempt_state, usage_quality, cost_quality;
~~~

Revisar primero la identidad de operación y su
historial; no consultar ni copiar claim_token para diagnosticar. El puerto Java interno ofrece
pending(limit), recover(limit), recoverPhysical(limit) y reconcile(...). No hay endpoint,
scheduler ni consola administrativa nuevos.

Un HELD vencido puede recuperarse sin gasto autorizado. Un EXPOSED o intento UNKNOWN requiere
evidencia: no liberar por TTL, no reenviar con la misma identidad y no usar SUM(cost_usd) como
prueba de costo total cuando hay valores desconocidos. Conservar la referencia que justifica
cada reconciliación. La aprobación de su política y de una interfaz operativa queda pendiente.

Ante una falla de persistencia, el permiso no habilita SDK si la preparación no terminó. Si la
falla ocurre después del proveedor, la fila pendiente permite reconocer incertidumbre; no prueba
que pueda reconstruirse el uso sin colaboración del proveedor. No hay spool alternativo con
contenido ni claves. Mantener el cobro apagado y diagnosticar la base por los mecanismos del
entorno; este incremento no despliega ni reconfigura infraestructura.


Las fallas del adaptador se clasifican internamente como PERSISTENCE_UNAVAILABLE y conservan
la causa. Una falla al recibir el resultado del commit puede dejar autorización durable: no
deducir rollback, no repetir el callback y no liberar fondos por esa excepción. Consultar
identidad/estado y conciliar con evidencia. El IT de pérdida de acknowledgement prueba este caso
sobre un commit PostgreSQL real.

La métrica llm.gateway.economy.rejections etiqueta solamente command
(RESERVE/AUTHORIZE/PREPARE/CONFIRM) y reason tipado. Sirve para distinguir falta de capacidad,
claim obsoleto, conflicto y persistencia; no reemplaza las filas ni permite calcular saldo.
Los flags apagados se rechazan antes de consultar el ledger. Las métricas no registran causas
arbitrarias, tokens de claim, credenciales ni datos de estudiantes.


Diagnóstico agregado de la bitácora nueva, sin confundir costo desconocido con cero:

~~~sql
SELECT count(*) AS attempts,
       count(*) FILTER (WHERE cost_quality = 'UNKNOWN') AS unknown_cost_attempts,
       sum(cost_usd) AS known_cost_subtotal
FROM llm.ai_call_log
WHERE attempt_state <> 'LEGACY';
~~~

known_cost_subtotal es solamente el subtotal disponible; no representa gasto total cuando
unknown_cost_attempts es mayor que cero. No usar el contador Micrometer de costo calculado como
fuente de liquidación o de reconstrucción después de un reinicio.

| Motivo interno | Diagnóstico del núcleo |
|---|---|
| IDEMPOTENCY_CONFLICT | Comparar comando/fingerprint y cuenta originales; una clave no puede cambiar de significado. |
| STALE_CLAIM | El dueño perdió capacidad; revisar el estado durable antes de continuar con otro claim. |
| ATTEMPT_IN_FLIGHT / UNCERTAIN_RESULT | No reenviar por TTL ni por replay; conservar exposición y buscar evidencia del intento. |
| PERSISTENCE_UNAVAILABLE | Distinguir fallo previo al despacho de respuesta de commit perdida; consultar identidad estable cuando la base vuelva a responder. |
| INSUFFICIENT_BALANCE | La reserva no cabe en la capacidad vigente; no se fabrica tarifa ni una asignación alternativa. |

Estos motivos no fijan códigos HTTP públicos. La operación de apertura o conciliación y su
autorización humana requieren el procedimiento acordado antes de activar el incremento.



## Registro físico durable — incremento Sprint 3 desactivado

Esta capacidad pertenece a la feature económica, todavía sin activación ni despliegue.
Su [diseño](economia-durable.md) y [matriz de pruebas](economia-durable-pruebas.md)
distinguen los resultados actuales de los antecedentes de consolidación.

Los defaults `llm.gateway.economy.observation-enabled=false` y
`llm.gateway.economy.charging-enabled=false` se conservan. La observación conectada usa
`ai_call_log` como única bitácora física y sustituye la escritura de AiCallLogWriter para
el recorrido de GatewayExecutor. El buffer de llamadas y las métricas siguen siendo diagnósticos;
el costo físico durable puede ser distinto del cálculo legacy y puede ser desconocido.

| Señal | Interpretación | Acción interna |
|---|---|---|
| Sin fila después de fallo Vault/validación | No se autorizó entrada al adapter | Revisar dependencia con Picco; no inventar consumo ni modificar Vault |
| AUTHORIZED vencido | Hubo intención durable; no prueba envío ni costo cero | Ejecutar recuperador interno acotado en un entorno autorizado; conserva UNKNOWN, sin resend |
| TIMEOUT con tokens reportados | El proveedor respondió después del límite del llamador o se obtuvo evidencia tardía | Conservar la misma identidad, uso y precio; ningún cargo lógico automático |
| UNKNOWN o costo NULL | Falta evidencia suficiente del uso o del precio | Conciliar con evidencia histórica por puerto interno; no sustituir NULL por cero |
| PERSISTENCE_UNAVAILABLE | Falló preparación, evidencia o commit; el efecto puede ser incierto | Detener retries/failover económicos y diagnosticar PostgreSQL; no repetir envío |
| Replays de prepare/authorize | La identidad ya tiene autorización | Nunca tratar false como permiso de red |
| EXPOSED con claim vencido | Saldo lógico retenido y expuesto | No liberar por TTL; conciliación explícita con referencia y generación |

Para diagnóstico local autorizado, consultar metadatos por request_id o gateway_operation_id:
id, attempt_sequence, deployment_id, credential_id, credential_scope, attempt_state, outcome,
usage_quality, cost_quality, precio aplicado y observed_at. No consultar ni exportar secretos,
prompts o respuestas. Los eventos económicos son trazabilidad de transiciones, no otra tabla de
consumo que deba sumarse. Este documento no autoriza ejecutar SQL ni migraciones en producción.

V142/V143 pertenecen al ledger y la evidencia física; V144 protege la atribución inmutable de la
credencial. V138/V139 conservan la implementación de Picco y V140 pertenece a Moderación.
V141 está reservada a la propuesta de #187; no se incorpora su código pendiente. Un esquema experimental que hubiera
aplicado las antiguas V138/V139 o V140–V142 económicas no se actualiza con repair ni out-of-order: usar una
base descartable limpia o un plan de migración expresamente aprobado para ese entorno.

La recuperación no tiene ruta HTTP pública ni scheduler habilitado. Continúan pendientes el
acuerdo G177, la activación económica, los débitos F7 y la integración de Calibración/streaming
administrativo. No se deben activar flags generales para cubrir esos recorridos por inferencia.
La cobertura de lifecycle global y el fallo Windows de RagAlertsPromtoolTest se informan en la
matriz; nunca se ocultan cambiando reglas o excluyendo tests.

### Diagnóstico del gate local de este cierre

En develop 74c719b5, verify falló en RagAlertsPromtoolTest al resolver bash de WSL con una
ruta Windows (exit 127). El mismo script, sin cambios en este delta, pasó con Git Bash
explícito en el corte anterior; esa ejecución manual no reemplaza el gate. Coordinar la
corrección con el dueño de esa validación, sin editar pruebas RAG desde este incremento.

Un cierre anterior con baseline 2f4cf94a produjo un dump que ubicó la espera en el shutdown
de Hikari y un worker de ingestión RAG esperando conexión. Se conservaron el dump y los logs;
no se atribuye una causa definitiva. No se reprodujo ese aviso en los 1.039 IT del nuevo
baseline ni en la repetición de los 50 económicos. No se alteraron pools ni timeouts ajenos.
La [matriz vigente](economia-durable-pruebas.md) distingue intentos fallidos, repeticiones,
omisiones, comandos, cobertura y los gates que todavía impiden declarar lista la PR.
