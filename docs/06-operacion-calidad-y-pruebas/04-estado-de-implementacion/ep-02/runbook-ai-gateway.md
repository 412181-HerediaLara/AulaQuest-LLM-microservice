# Runbook — AI Gateway (llm-service)

## Cómo funciona una llamada
`ModelInvocationService.invoke` → busca la función en `function_model_config` → elige el adaptador
por proveedor → chequea presupuesto → chequea circuit breaker del proveedor → llama con timeout y
hasta 3 intentos en el perfil legacy → valida el formato → registra latencia/costo/resultado.
TUTOR usa el perfil específico descrito abajo: no habilita retries del Gateway.

La política es configurable sin tocar código: `llm.gateway.resilience.*` (`max-attempts`, `backoff-ms`,
`breaker-min-calls`, `breaker-failure-rate`, `breaker-open-wait-s`, o las variables `LLM_GATEWAY_*`) y
`llm.gateway.pricing.usd-per-1k-tokens.<proveedor>`. Embeddings y el chat de prueba admin pasan por el mismo camino.

## Catálogo de modelos
- Proveedores con adaptador: `fake` (pruebas) y `groq` (real, requiere `GROQ_API_KEY`).
- Ver/cambiar el modelo de una función: `GET`/`PUT {private-path}/model-assignments/{function}`
  (`tutor`, `evaluator`, `moderator`, `generator`, `embedding`). Rige de inmediato, sin redeploy.
- Solo `TUTOR` y `EVALUATOR` tienen schema de salida; asignar otra función a un proveedor hace fallar la validación.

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
| Logs `ALERTA proveedor X breaker ... OPEN` | Idem | Revisar estado del proveedor y `GROQ_API_KEY`/cuota del lado del proveedor |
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
los perfiles legacy conservan el default SDK. No hay persistencia de candidatos, auditoría durable
ni cambio de contratos en este bloque.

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
