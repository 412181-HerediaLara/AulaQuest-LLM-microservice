# 08 — Registro de consumo de IA, calidad del costo y consultas

## Robustez de productores de consumo

Los consumidores de agente, evaluación y RAG separan sus transacciones de negocio de
la invocación al modelo. Un rollback de nota/material/outbox no elimina hechos físicos
ya registrados; un worker cuyo claim venció no puede aplicar un resultado sobre la
generación nueva. Cada intento conserva su evidencia, incluido fallo y failover, sin
trasladar todo el gasto al ganador ni convertir desconocidos en cero.

El cierre no cambia precisión, tarifas, saldos ni pagadores. Consultar
[escenarios y límites F01–F29](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/robustez-flujos-gateway.md)
y el [catálogo para consumidores](../contracts/equipos/manejo-errores-ia.md).

## Créditos y evidencia administrativa

Las nuevas proyecciones 4.14.0 separan saldo financiero en Créditos de estadísticas
físicas de tokens. El historial financiero procede del ledger, nunca de sumar
ai_call_log; los intentos físicos se agregan independientemente de sus revisiones
de liquidación. El detalle ADMIN conserva el snapshot aplicado, sin llamarlo
verificado si esa aprobación no está registrada. Desconocidos siguen null.
Reservas y deuda no se presentan como nuevos cargos. Contrato y limitaciones:
[Créditos estudiantiles](../contracts/equipos/creditos-estudiantes.md).

La proyección docente /courses/{cohort}/ai-consumption/credits y sus variantes
students e history agrega Créditos y USD desde las mismas fuentes, previa lectura
autorizada en Courses. Incluye todos los dominios/scopes físicos sin imputarlos
automáticamente al alumno; el histórico económico solo añade dominio acreditado
por el intento o la operación persistidos. No modifica reportes docentes anteriores.

> ai_call_log es el registro canónico de consumo físico. El camino legacy usa una cola y
> cálculos/estimaciones; no garantiza una fila por cada invocación ni una factura exacta.
> La feature económica de Sprint 3 añade un camino durable opt-in, con flags apagados.
> Las consultas y contratos existentes siguen siendo informativos: no activan saldo.

Para la arquitectura y los recorridos actuales, leer
[AI Gateway interno](../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md).
La [matriz EP-02](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable-pruebas.md)
separa evidencia y límites. El contrato HTTP de consumo está publicado; las pantallas
son de Back Office. La [matriz por endpoint y guía E2E](../contracts/equipos/tema-12-consumo-ia-pantallas.md#9-matriz-operativa-verificada--base-e66a29a57-2026-10-18)
distingue autorización humana vigente, restricciones M2M y comprobaciones pendientes del Gateway real.

## Qué se guarda

### Separación económica vigente en el cierre 4.13.1

- Tutor con key USER personal: el pagador externo es el docente; se registra el intento,
  pero no se liquida contra el saldo individual. Si cae al sistema, solo sus intentos
  autorizados y los auxiliares del sistema generan liquidaciones del alumno.
- ONNX efectivamente en proceso: sin factura externa; conserva el registro físico, sin
  inventar precio, credencial o liquidación. Si no existe tarifa de catálogo, la fila
  informativa puede conservar cost_usd NULL: no se reescribe como un cero tarifado.
- Proveedor externo: fallback genérico o precio ausente nunca habilitan ENFORCE. Un costo
  desconocido continúa siendo desconocido; no se transforma en cero.
- El dominio practical_grader incorporado en V177 corresponde a corrección institucional,
  no a gasto del alumno. Los clientes con catálogo estático de diez dominios deben admitirlo.
- Los totales informativos, personal_keys y el saldo financiero son conceptos distintos;
  no deben sumarse como si representaran dinero disponible de una misma cuenta.

Los flujos y límites están en la arquitectura y el runbook EP-02. Estas correcciones son
código de la rama: no acreditan precios cargados, un SHA desplegado ni aceptación frontend.

Base V82, extendida por V138/V139 de #182, V146–V148 económicas de #190 y V149–V152 de Picco.
V157 amplía exclusivamente la correlación request_id a 200 caracteres, sin truncar identidad.
Solo metadatos de la llamada; **nunca** el texto del
pedido, de la respuesta, soluciones ni material secreto de credenciales.

| Columna | Obligatoria | Nota |
|---|---|---|
| `occurred_at` | Sí | Legacy: momento de escritura; durable: preparación anterior al adapter, UTC |
| `function_key` | Sí | `TUTOR`, `EVALUATOR`, `MODERATOR`, `GENERATOR`, `EMBEDDING`, `SOCIAL_MODERATION`, `SOCIAL_MODERATION_QUEUE`, `SOCIAL_MODERATION_BATCH`, `OPEN_ANSWER_GRADER` |
| `provider`, `model` | Sí | `unknown` si no se conocen |
| `domain` | Sí | Lista cerrada; por defecto `unattributed` |
| `course_cohort_id`, `user_id` | No | Sin curso la llamada se muestra como `PLATFORM` en las consultas |
| `course_ai_enabled` | No | Legacy: CourseAiEnabledPort; durable: snapshot CourseAiModePort, true/false/NULL (UNKNOWN), sin deducir modo del dominio |
| `input_tokens`, `output_tokens` | No en esquema económico | Reportados, parciales, estimados o NULL; consultar usage_quality |
| `cost_usd` | No en esquema económico | NUMERIC(24,8); NULL desconocido. Un error físico no significa costo cero |
| `latency_ms`, `outcome`, `attempts` | Sí | Legacy usa GatewayUsageLog.Outcome; económico usa VALID/INVALID/FAILED/TIMEOUT/UNKNOWN |
| `request_id`, `traceparent` | Requeridos por núcleo económico | MDC propagado; ambos recorridos conservan hasta 200 caracteres de request_id; el económico rechaza metadatos inválidos |
| `gateway_operation_id`, `attempt_sequence`, `deployment_id` | Camino económico | Identidad/correlación y destino del intento |
| `economic_operation_id` | Solo con ledger lógico | NULL en observación física sin cargo |
| `attempt_state`, `usage_quality`, `cost_quality` | Sí, default LEGACY | Separan estado técnico, procedencia del uso y calidad del costo |
| `credential_id`, `credential_scope` | Credencial efectiva cuando se conoce | GLOBAL/COURSE/USER; no decide el pagador lógico. Una USER reutilizada conserva su identidad en distintos cursos |
| Snapshot de precio y `observed_at` | Camino económico | Tasas/origen/vigencia, referencia de reconciliación y última observación |

El usuario es dato personal. La retención propuesta es de 13 meses de detalle; está pendiente de
confirmar por el responsable de datos y **todavía no hay un proceso que borre filas vencidas**.

## Índices

| Índice | Tabla | Columnas | Para qué |
|---|---|---|---|
| `ai_call_log_time_idx` | `ai_call_log` | `occurred_at` | Consumo por día, semana y mes |
| `ai_call_log_course_time_idx` | `ai_call_log` | `course_cohort_id, occurred_at` | Consumo por curso en un rango |
| `ai_call_log_domain_time_idx` | `ai_call_log` | `domain, occurred_at` | Consumo por dominio en un rango |
| `ai_call_log_provider_time_idx` | `ai_call_log` | `provider, occurred_at` | Consumo acumulado por proveedor (V88) |
| `uq_ai_model_price_current` | `ai_model_price` | `provider, model, effective_from` | Un solo precio por modelo y vigencia |

## Dominios

`tutor`, `agent`, `personalized_challenge`, `evaluator`, `rag`, `moderation`, `generator`,
`open_answer_grader`, `platform` y `unattributed`. Un valor fuera de la lista falla con
`IllegalArgumentException` en `AiCallDomain.parse` y la base lo rechaza con un `CHECK`.

## Cómo informa una función su dominio, curso y usuario

`GatewayExecutor.Spec` tiene un cuarto componente opcional, `AiCallAttribution(domain, courseCohortId,
userId)`. El constructor de tres argumentos sigue funcionando y equivale a `AiCallAttribution.NONE`,
así que quien todavía no lo informa no se rompe.

Quien invoca abre un alcance alrededor de su llamada y el servicio de modelos lo lee al armar el `Spec`:

```java
var result = AiCallScope.with(
    new AiCallAttribution(AiCallDomain.TUTOR, courseCohortId, learnerId),
    () -> modelInvocationService.invokeWithActor(...));
```

El alcance vale solo en el hilo que lo abre y se cierra siempre. `AiCallScope.propagate` captura
explícitamente atribución, operación física y MDC para workers; el streaming administrativo lo utiliza.
No existe herencia implícita. `AiCallAttribution.lenient` acepta ids
como texto y deja vacío el que no sea UUID.

| Función | Dominio | Dónde se informa | Estado |
|---|---|---|---|
| Tutor y su clasificador de intención | `tutor` | `TutorInteractionService`, todo el turno | Atribuye curso y alumno |
| Agente | `agent` | `AgentMentionService`, la llamada al modelo | Atribuye curso; el alumno solo si su id es UUID |
| Evaluador de intentos | `evaluator` | `AttemptEvaluationService.invokeModel` | Atribuye curso y alumno |
| Generador | `generator` | `QuestionDraftProducer` y `DraftReviewService` (regeneración) | Atribuye curso y docente |
| RAG: chat y reindexado | `rag` | `RagChatService`, `RagReindexService` | Atribuye curso; sin usuario |
| RAG: ingesta e indexado | `rag` | `RagIngestionService` (subida y diagramas) y `RagMaterialIndexer` (jobs de Cursos) | Atribuye curso; sin usuario |
| Moderación del chat | `moderation` | `ModerationCandidateDecisionService` y `ModerationRemoderationWorker` | Atribuye curso y emisor (`llm.moderation.via-gateway`, `true` por defecto); con `false` no pasa por el Gateway (ver abajo) |
| Moderación por lotes (corpus) | `moderation` | `GatewayModerationClassifier`, si el llamador no abrió alcance | Sin curso ni usuario |
| Corrector de abiertas | `open_answer_grader` | `AiCorrectionRefiner`, `GatewayOpenAnswerJudge` | Atribuye curso; sin usuario |
| Desafío personalizado | `personalized_challenge` | — | No hay código que lo use todavía: el panel lo muestra en cero |
| Calibración | `platform` | RealCalibrationExecutor y frontera física de CalibrationProviderAdapter | Cohorte de la ejecución si existe; usuario desconocido NULL; cada retry es físico, sin otra cuota |
| Evaluación en sombra | `platform` | `ShadowEvaluationRunner` | Sin curso ni usuario |
| Benchmark del RAG | `platform` | `RagBenchmarkService` | Sin curso, para no descontar de la bolsa del curso medido |
| Prueba de modelo del ADMIN | `platform` | `ProviderCredentialController` (prueba y chat de prueba) | Sin curso ni usuario |

Los embeddings pedidos sin atribución explícita (`embed(texto, timeout)`) toman la del alcance del
llamador (`AiCallScope.current()`), igual que el modo durable; antes quedaban `unattributed` aunque se
pidieran dentro de un alcance.

El agente se atribuye al dominio `agent`, siempre distinto de la función. Sin fila propia usa la función
`TUTOR` (hereda su modelo, presupuesto y breaker); con una fila global o de curso usa `AGENT`, con su
modelo, presupuesto y breaker propios. La función y el dominio siguen siendo cosas distintas.

La conexión lógica del cierre Sprint 3 envuelve solamente la invocación principal de Tutor,
con su identidad autenticada y su Idempotency-Key/fingerprint original. El clasificador, el
agente y RAG no adquieren cargos por compartir la función TUTOR. La política interna no tiene
implementación productiva ni tarifas por defecto; ambos flags económicos continúan apagados.
Calibración conserva su cuota y retries de #206; cada despacho tiene sesión física propia,
sin cargo lógico. La respuesta cruda queda UNKNOWN hasta su validación posterior. La cohorte
sale de la ejecución y no se deduce un usuario desde la key. El worker usa una raíz técnica
por ejecución (request_id=runId), no una correlación HTTP original reconstruida.

Las consultas de consumo siguen contando intentos físicos, no operaciones ni cargos lógicos.
El total de tokens conserva cada contador conocido aunque el otro sea NULL. Los importes son
subtotales conocidos: un costo NULL no prueba costo cero. El failover puede producir varias
filas físicas y una sola confirmación lógica; no deben sumarse ambas magnitudes como gasto.

## Cálculo legacy y costo físico con calidad explícita

### Presupuesto individual prospectivo (2026-10-20)

El modo nuevo PROVIDER_COST liquida el mismo intento durable, no el resultado agregado del
Gateway. Un failover puede tener varios hechos físicos y varios débitos sustentados, nunca
dos débitos por reentregar la misma evidencia. Se conservan proveedor, deployment, alcance
GLOBAL/COURSE/USER, snapshot de precio y atribución originales. El pagador se transmite
separado de la función técnica: embeddings del Tutor pueden consumir su cuenta de alumno.

El primer flujo conectado es Tutor. Seguridad/moderación institucional, evaluación,
calibración, ingesta, shadow y mantenimiento no pasan a cobrar alumnos por esta ampliación.
La recuperación de cohorte conserva dominio y usuario del contexto de esa misma cohorte,
incluido Tutor; sin contexto mantiene AGENT sin usuario. Nunca hereda un alumno de otra
cohorte. El embedding del retrieval no pierde su atribución al cambiar al worker.
La ampliación multidominio de la rama incorpora agente y núcleo RAG opt-in con la misma
cuenta y liquidación. No acredita su despliegue: RAG HTTP estudiantil sigue condicionado
por #230. El agente conserva actor/cohorte/fingerprint y token de procesamiento (V166);
replay legítimo no repite embeddings ni generación y un replay ambiguo falla cerrado.
Seguridad y evaluación institucional suspenden explícitamente la capacidad del alumno,
sin perder sus hechos físicos. La suspensión económica compartida (V167) no representa
fondos declarados ni una segunda wallet y está apagada por defecto.
Costo conocido o estimado sustentado se liquida con ocho decimales; evidencia posterior
ajusta por delta. Uso parcial deja retención, ausencia de precio/uso no produce débito cero.
Un saldo negativo por costo tardío es visible y bloquea nuevas admisiones.

WARN de fallback (#249) sigue siendo observabilidad informativa, **no aprobación de tarifa**.
Para admitir requiere binding explícito del destino/configuración y tarifa específica
vigente; no se usa la tarifa genérica legacy. El SQL de precios no autoriza por sí solo el
enforcement ni valida todos los endpoints comerciales compatibles con un mismo protocolo.
Los endpoints informativos mantienen `consumed_usd` y unidad de `calls`; los saldos financieros
se consultan en las APIs financieras existentes. OpenAPI 4.3.0 documenta los rechazos
económicos RAG sin cambiar DTO de consumo ni ampliar su autorización. No sumar reportes
físicos y saldos como dos costos independientes.

### Camino legacy: estimación informativa

`AiCallCostCalculator` calcula con `BigDecimal` y 8 decimales:

1. Si existe un precio vigente en `llm.ai_model_price` para `(provider, model)`:
   `entrada/1000 × usd_per_1k_input + salida/1000 × usd_per_1k_output`. Se cachea 60 segundos.
2. Si no, el precio por proveedor de `llm.gateway.pricing.usd-per-1k-tokens` aplicado al total de
   tokens (comportamiento previo).
3. Si tampoco hay, el costo es `0`.

Si la base no responde al leer precios, usa el último precio conocido o el de la configuración.

Los precios del catálogo son datos administrados con vigencia. Este documento no autoriza
cargas en producción ni fija valores monetarios oficiales.

Rige el precio con `effective_from` más reciente que no sea futuro. Tabla vacía: nada cambia.

El script manual `scripts/sql/ai-model-price-verificados.sql` conserva únicamente las tarifas Groq
`openai/gpt-oss-120b`, `openai/gpt-oss-20b` y `qwen/qwen3.8-27b`, con la fuente y fecha documentadas
en [la medición EP-05](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-05/medicion-modelo-real.md),
y el safeguard de moderación `openai/gpt-oss-safeguard-20b` (USD 0.075/M entrada, 0.30/M salida,
[ficha oficial de Groq](https://console.groq.com/docs/model/openai/gpt-oss-safeguard-20b) consultada
el 2026-10-23) bajo sus tres claves de gateway: `groq-moderation`, `groq-moderation-batch` y
`groq-moderation-queue`. Sin esas filas cada llamada de moderación deja
`event=ai_model_price_missing pricing_source=PROVIDER_FALLBACK` y el panel marca el costo como estimado.
El nombre del script no constituye autorización operativa ni acredita vigencia comercial actual:
el dueño del costo debe confirmar la carga en el entorno correspondiente. `gemini-embedding-001`
queda **fuera del INSERT ejecutable**, pendiente de confirmación según
[la medición EP-09](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/medicion-costo-embeddings-y-vista-kmrr.md#pendiente).
La coincidencia de una cuenta de tokens no prueba la aprobación de una tarifa.

El script es idempotente por `(provider, model, effective_from)` mediante `ON CONFLICT DO NOTHING`:
repetirlo no duplica ni sobrescribe precios administrados. Una tarifa nueva requiere otra vigencia.
No recalcula registros históricos. La consulta final enumera modelos usados **sin tarifa vigente ahora**,
aplicando `effective_from <= CURRENT_TIMESTAMP`, igual que `AiModelPriceRepository.findEffective`.
El campo es TIMESTAMPTZ y no hay columna de expiración. Una tarifa futura no oculta un faltante actual.
La consulta no certifica la tarifa vigente a la fecha de cada llamada histórica. Las consultas del
script pueden ejecutarse separadas del INSERT para auditar sin cargar datos. No es una migración Flyway.

`AiCallCostCalculator` distingue operativamente estos casos sin cambiar la fórmula legacy:

| Tarifa utilizada | Señal | Interpretación |
|---|---|---|
| Modelo con tarifa vigente | Sin aviso de fallback | Tasas separadas de entrada y salida del catálogo |
| Falta tarifa del modelo; existe configuración por proveedor | WARN `event=ai_model_price_missing`, `pricing_source=PROVIDER_FALLBACK` | Estimación informativa, incluso si el fallback fue configurado en cero |
| Sin tarifa del modelo ni fallback | WARN con `pricing_source=MISSING` | El cero legacy histórico no acredita gratuidad ni costo conocido |
| Modelo local que el adaptador instalado certifica como no facturable | Sin aviso; costo `0` sin consultar el catálogo | Cómputo en proceso (`onnx-local`); no requiere fila en `ai_model_price` |

La certificación del modelo local la da el adaptador (`ProviderAvailabilityPort.isNonBillableLocalModel`), no el
precio: un modelo local mal configurado, que el adaptador no certifica, sigue en las filas anteriores con su WARN.
El WARN identifica solo proveedor/modelo (sin caracteres de control), una vez por par y por instancia
del calculador; no incluye credenciales, prompts ni respuestas. Ambos avisos llevan
`legacy_cost_only=true`. La ausencia de WARN no certifica la factura del proveedor.
El catálogo y los deployments del entorno determinan qué modelos necesitan carga; el código de esta
rama no demuestra que un servidor tenga los precios instalados.

Antes de descontar o bloquear presupuestos individuales se requiere política aprobada y evidencia
de costo adecuada. Agregar el aviso **no vuelve confiable el fallback para cobrar**. Tampoco resuelve
los ceros históricos ni autoriza su recálculo. La observación durable conserva NULL/UNKNOWN sin
precio suficiente; esta corrección no convierte esos valores en cero, no altera el ledger ni activa
flags económicos. Back Office conserva los DTO, advertencias y subtotales informativos vigentes.

### Camino durable opt-in de Sprint 3

GatewayPhysicalAccounting consulta findSnapshot al preparar cada intento y conserva el precio
con origen/vigencia. No usa los fallback monetarios anteriores como precio físico comprobado.
Sin precio o con uso insuficiente conserva NULL y calidad UNKNOWN. CALCULATED es cálculo con
tokens reportados y catálogo; ESTIMATED incluye estimación de uso. Ninguno prueba la factura real.
Con el flag activo solo PhysicalAttemptPort escribe ese intento; AiCallLogWriter no lo duplica.
Los reportes existentes agregan subtotales conocidos: necesitan el acuerdo F7 para presentar
calidad y separación comercial GLOBAL/COURSE. No convertir UNKNOWN a consumo gratuito.

## Contadores del presupuesto diario

`GatewayBudget` sigue siendo el que corta por tope diario. Al arrancar, `GatewayBudgetRestorer`
reconstruye sus contadores del día UTC con las llamadas `OK` de `ai_call_log`, para que un reinicio no
los ponga en cero. Si la base no responde, el servicio arranca igual con los contadores en cero.

## Dato "el curso usa IA"

`GatewayUsageLog` pregunta a `CourseAiEnabledPort.findAiEnabled(courseCohortId)`. Responde
`GatewayCourseAiEnabledClient`, que lee `ai_enabled` de la cohorte en Courses por el Gateway
(`GET /api/course/course-cohorts/{id}`, scope `course.cohorts.read`) con una caché de 10 s (historia
ref 7692). La propiedad global `llm.consumption.course-ai-enabled` ya no existe.

Si el dato se desconoce (Courses no responde o devuelve 403), la fila se registra con
`course_ai_enabled = true` a propósito: es solo la etiqueta del registro y evita ocultar consumo real
en los reportes. No decide el camino de ejecución; para eso `CourseAiModePort` resuelve «sin dato»
como `UNKNOWN`, que no habilita gasto.

## Consultas de consumo (etapa 3)

Seis endpoints bajo `/api/llm/admin/consumption/**`, publicados en
[`llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml) (versión vigente en el YAML). Solo ADMIN: el Gateway
inyecta `X-User-Roles` y la sesión debe traer el scope `llm.golden-set.manage` (no hay un scope propio de
consumo todavía). Sin identidad responde 401 y sin el rol 403.

| Endpoint | Qué devuelve |
|---|---|
| `GET /summary` | Mes frente al techo (`month`) y saldo total de proveedores (`balance`) |
| `GET /providers` | Declarado, consumido y restante por proveedor con uso |
| `PUT /providers/{provider_key}/funds` | Declara el total aportado vigente de un proveedor |
| `GET /domains` | Consumo por dominio, ordenado por costo |
| `GET /domains/{domain}` | Un dominio con modelos y latencia p50 y p95 |
| `GET /timeseries` | Evolución por `day`, `week` o `month` (`granularity` es obligatoria) |

Reglas comunes:

- **Filtro:** `from` y `to` (fecha ISO, UTC, ambos inclusivos; por defecto el mes en curso hasta hoy) e
  `include_non_ai` (por defecto `false`). Con `false` quedan fuera las llamadas de cursos con
  `course_ai_enabled = false`; las llamadas sin curso se cuentan siempre. `/providers` no usa rango.
- **Dinero:** cadena decimal en USD con 4 decimales (`"16.7500"`), nunca número JSON. La base guarda 8
  decimales; el redondeo ocurre una sola vez, al armar la respuesta.
- **Estimado:** toda respuesta trae `estimated: true`.
- **Privacidad:** ninguna respuesta trae prompts, respuestas, alumnos ni cursos.
- **Evolución:** sin huecos (los períodos vacíos traen ceros), semana ISO y mes calendario en UTC,
  `is_partial` en el período que no terminó, rango máximo de 12 meses.
- **Resumen del mes:** se mide desde el día 1 del mes de `to`, sin importar `from`. La proyección es
  lineal (costo / días transcurridos × días del mes). El techo sale de
  `llm.consumption.monthly-ceiling-usd` (20 por defecto).

### Saldo por proveedor y carga de fondos

Límite F7 del incremento económico: las consultas legacy no implementan aquí la nueva
liquidación por credencial comercial. La regla de descontar fondos globales solo por GLOBAL
y de conservar el control de curso también con COURSE debe coordinarse con Picco. Estos
reportes no deben confundirse con el saldo protegido de una cuenta del ledger.


Migración `V88__ai_provider_funds.sql`: tabla `llm.ai_provider_funds` y el índice
`ai_call_log_provider_time_idx` sobre `ai_call_log (provider, occurred_at)`.

| Columna de `ai_provider_funds` | Nota |
|---|---|
| `provider_key` | En minúsculas |
| `amount_usd` | `NUMERIC(12,4)`, ≥ 0. Es el **total aportado vigente**, no un incremento |
| `reason` | Obligatorio en la API, hasta 500 caracteres |
| `created_by`, `created_at` | Administrador que declaró y cuándo |

La tabla es append-only: la fila más reciente de un proveedor es la vigente y el historial se conserva.

- **Saldo:** `restante = declarado − consumido` y puede ser negativo. `consumido` es el acumulado de
  `ai_call_log` (sin rango) y respeta `include_non_ai`. Un proveedor sin llamadas no aparece en `GET /providers`.
- **Sin consulta en vivo:** no hay adaptador de proveedor, así que todo ítem es `DECLARED_ONLY` y
  `live_credit` es `null`. `last_funds_update` es `null` si nunca se declaró.
- **Carga:** `PUT` exige `Idempotency-Key` (UUID). Misma clave y mismo cuerpo devuelve la respuesta original
  sin duplicar; misma clave con otro cuerpo responde 409. Cada carga se audita en `llm.audit_events`
  (`consumption.provider-funds.declared`) con autor, motivo, `request_id` y `traceparent`. Un proveedor sin
  llamadas ni despliegue habilitado responde 404.
- **Nombre para mostrar:** `llm.consumption.provider-names` (`clave=Nombre,clave2=Nombre2`). No está en
  `application.yml`: sin ella `display_name` es la propia clave.

### Errores

`application/problem+json` con `type` `urn:tpi:llm:problem:<slug>` y la extensión `error`
(`AiConsumptionExceptionHandler`, limitado a estos endpoints):

| Estado | `error` | Cuándo |
|---|---|---|
| 401 | — | Sin identidad. Lo emite el filtro de seguridad compartido: `type` `https://tpi.utn.frc/errors/no-autenticado` y sin `error` |
| 403 | `forbidden` | No es ADMIN |
| 404 | `not_found` | Dominio o proveedor desconocido |
| 409 | `idempotency_conflict` | `Idempotency-Key` con otro cuerpo o todavía en curso |
| 422 | `invalid_parameter` | Parámetro inválido; trae `parameter` con su nombre |
| 422 | `invalid_amount` | Monto negativo, con más de 4 decimales o ilegible |
| 503 | `dependency_unavailable` | La base no responde; trae `retry_after` (30) y ningún detalle interno |

El servicio devuelve `X-Request-Id` en la respuesta. No devuelve `traceparent`: lo recibe, lo deja en los
logs y en la auditoría, pero no lo repite (lo decide `RequestCorrelationFilter`, compartido).

## Bolsa del curso y reparto del profesor (etapa 4, HU J)

El ADMIN fija cuánto dinero de IA tiene un curso y el docente lo reparte entre sus alumnos. Es informativo: un
alumno que gasta todo se muestra, no se corta el uso (`enforcement: INFORMATIVE`). Publicado en el OpenAPI 3.7.0.

| Endpoint | Quién | Qué hace |
|---|---|---|
| `PUT /admin/courses/{course_cohort_id}/ai-budget` | ADMIN | Fija el total; cada total distinto agrega una versión |
| `GET /courses/{course_cohort_id}/ai-budget` | Docente activo del curso | Total, asignado, disponible y consumido |
| `GET .../ai-budget/students` | Docente activo del curso | Alumnos con dinero asignado |
| `PUT .../ai-budget/students/{student_id}` | Docente activo, `Idempotency-Key` | Asigna un monto total a un alumno |
| `POST .../ai-budget/students/bulk` | Docente activo, `Idempotency-Key` | El mismo monto a varios, todo o nada |
| `GET /me/ai-budget?course_cohort_id=` | El propio alumno | Lo suyo y solo lo suyo |

Migración `V91__course_ai_budget_and_student_allocation.sql`: `llm.course_ai_budget` (total versionado) y
`llm.student_ai_allocation` (monto total por alumno), ambas append-only, y el índice
`ai_call_log_course_user_idx` para sumar lo consumido por alumno y curso. Sin claves foráneas: los cursos y los
alumnos viven en otros servicios.

Reglas:

- **Monto absoluto:** `allocated_usd` es el total asignado al alumno, no un incremento; reasignar reemplaza. El
  tope usa el aumento neto: bajar a un alumno libera dinero para otro.
- **Tope:** la suma asignada nunca supera el total (409 `budget_exceeded` con `available_usd`). Un curso sin
  bolsa tiene total 0.0000, así que rechaza cualquier asignación.
- **Mínimo:** nada se asigna por debajo de lo que el alumno ya consumió en ese curso, incluido el consumo de un
  curso sin IA (422 `invalid_amount` con `minimum_usd`).
- **Total del curso:** el ADMIN no puede bajarlo por debajo de lo ya asignado (422 con `minimum_usd`). Repetir el
  total vigente no crea una versión nueva. El motivo es obligatorio.
- **Concurrencia:** un lock por curso (`pg_advisory_xact_lock`) dentro de la transacción serializa las
  escrituras, así que dos asignaciones simultáneas no pueden superar el total. Las filas se fechan con
  `clock_timestamp()` al insertar, bajo el lock: `now()` es el inicio de la transacción y podría ordenar mal.
- **Idempotencia:** misma clave y mismo cuerpo devuelve la respuesta original sin duplicar; misma clave con otro
  cuerpo, 409. Un pedido rechazado libera su clave.
- **Membresía:** el docente y cada destinatario se validan contra Courses (`CourseMembershipPort`). Un
  destinatario que no es alumno activo hace fallar todo el pedido con 403; con Courses caído responde 503. El
  masivo admite hasta 500 alumnos. Courses responde de a un usuario, así que se consulta en paralelo, con
  hasta 8 consultas a la vez (`ActiveStudentCheck`); ante varias fallas decide la del primer alumno de la lista.
- **Auditoría:** cada total y cada reparto quedan en `llm.audit_events` con autor y motivo.
- **Origen del crédito:** cada asignación guarda su origen (`ADMIN_POOL`, `PROFESSOR_ASSIGNMENT`). Los orígenes
  `MARKET_PRIZE` y `MARKET_AUCTION` están previstos para un contrato futuro con Market y no existen: sumarlos
  exigirá otra migración.
- **Scopes:** los endpoints del docente y del ADMIN usan `llm.golden-set.manage`; `/me` usa el scope del tutor
  (`llm.tutor.interact`, servicio `practice-service`). Falta un scope propio de consumo.

El manejador de errores de consumo ahora también cubre estos endpoints. Una falla de Courses (503) ya no se
confunde con un 401.

## Consumo por profesor y por alumno (etapa 4, HU E)

`GET /api/llm/admin/consumption/users?role=PROFESSOR|STUDENT`, solo ADMIN, publicado en el OpenAPI 3.7.0.
**Apagado por defecto:** responde 404 mientras `llm.consumption.user-view-enabled`
(`LLM_CONSUMPTION_USER_VIEW_ENABLED`) sea `false`, hasta firmar la decisión de privacidad de abajo.
Decisión y riesgos de privacidad:
[`registro/2026-10-10-decision-vista-por-usuario-consumo-ia.md`](../registro/2026-10-10-decision-vista-por-usuario-consumo-ia.md).

- **Qué devuelve:** una fila por usuario y curso (`user_id`, `course_cohort_id`, asignado, consumido, restante,
  llamadas y tokens), la bolsa de cada curso de la página (`course_pools`) y la posición (`page`). Paginado:
  `size` por defecto 20 y hasta 100. Filtros: `role` (obligatorio), `course_cohort_id` e `include_non_ai`.
- **Qué no devuelve:** nombres (los resuelve el front con Identidad), contenido, historial ni el dominio de cada
  llamada. Es una excepción acotada a la regla de que el panel agregado no muestra alumnos.
- **Rol:** no se guarda. Se deduce por curso: con dinero asignado es alumno; con llamadas del generador, profesor;
  con llamadas del tutor, agente, evaluador, desafío personalizado o corrector de abiertas, alumno. Quien solo
  tiene llamadas de RAG, moderación, plataforma o sin atribuir no aparece en ninguna pestaña, y un profesor que
  solo usa el tutor aparece como alumno. La alternativa exacta (una columna `user_role`) exigiría otra migración.
- **Profesores:** asignado y restante en `0.0000`: no se les asigna dinero.
- **Auditoría:** cada consulta registra en `llm.audit_events` la acción `consumption.users.queried` con quién,
  cuándo y los filtros (`role`, `course_cohort_id`, `include_non_ai`, `page`, `size`); nunca el resultado. Se
  escribe antes de leer los datos y falla cerrada: si no se puede auditar, no se devuelve nada. Las consultas
  rechazadas (401, 403, 422) no dejan auditoría.
- **Fuera de alcance:** el cruce con los topes de cuota (historias ref 371 y 6765) queda para cuando esas
  historias existan.
- **Índice:** reutiliza `ai_call_log_course_user_idx` (V91); no agrega migración.

## Limitaciones conocidas

Las nuevas consultas docentes por cohorte filtran course_cohort_id y fechas en SQL antes de agregar,
sin depender del dueño de la key. Auditoría previa obligatoria; costo NULL conserva su semántica:
el DTO muestra subtotales conocidos con estimated=true, no costo exacto. Contrato, ejemplos y
verificación operativa de tarifa Qwen en [integración docente](../contracts/equipos/docentes-ia-consumo.md).
El catálogo versionado no prueba su carga en el servidor ni sustituye el binding financiero.

- La fila se escribe en un hilo propio (`AiCallLogWriter`) con una cola acotada: si la base se degrada
  la llamada de IA no espera. Con la cola llena (`llm.consumption.queue-capacity`, 1000 por defecto)
  se descarta la fila y queda un warning, y las filas en cola se pierden si el proceso muere. Para
  escribir en el mismo hilo (pruebas) se usa `llm.consumption.async-persist=false`.
- Los contadores del presupuesto se reconstruyen con las filas `OK` y con las que tienen costo
  mayor a cero. Un `TIMEOUT` de TUTOR que descontó del presupuesto pero con precio `0` (proveedor sin
  precio configurado) no se reconstruye.
- Los contadores son solo del día UTC, que es lo que corta. Los totales del mes son una consulta
  sobre esta tabla (ver "Consultas de consumo").
- Todo saldo de proveedor es el declarado: no hay consulta en vivo (`live_status` siempre
  `DECLARED_ONLY`).
- Las pantallas de consumo/fondos son responsabilidad de Back Office; su implementación y prueba
  integrada no se acreditan desde este repositorio. Los endpoints existentes sí están implementados.
- Los precios de la tabla no tienen API de administración: se cargan por SQL.
- No hay un proceso que borre las filas vencidas por la retención.

## Moderación social vía AI Gateway (MOD-H08)

Con `llm.moderation.via-gateway=true` (variable `LLM_MODERATION_VIA_GATEWAY`, **por defecto `true`**) los
clasificadores de moderación del chat corren dentro de `GatewayExecutor.run`. Con `false` rige el camino
anterior, con su propio breaker (`llm.moderation.resilience.*`); ponerlo en `false` es el rollback, sin cambiar
código.

**Riesgos aceptados al prenderlo por defecto** (decisión del equipo, sin las verificaciones de abajo hechas):
los topes diarios son provisorios, la latencia y las aperturas del breaker no se midieron en staging y el precio
`0.0` de omni no se confirmó contra la facturación. Si alguno falla en producción, la mitigación inmediata es
`LLM_MODERATION_VIA_GATEWAY=false` y reiniciar.

| Uso | Función | Clave de breaker y de costo (Groq / OpenAI) |
|---|---|---|
| Chat en vivo | `SOCIAL_MODERATION` | `groq-moderation` / `openai-moderation` |
| Cola de re-moderación | `SOCIAL_MODERATION_QUEUE` | `groq-moderation-queue` / `openai-moderation-queue`: un proveedor lento en la cola (timeout 5 s) no abre el breaker del chat |
| Calibración, completado de respuestas y corpus | `SOCIAL_MODERATION_BATCH` | `groq-moderation-batch` / `openai-moderation-batch` |

- **Presupuesto diario** por función, en `llm.gateway.budget.limits.<función>` (`max-calls`, `max-cost-usd`).
  Los valores por defecto son altos y provisorios: al agotarse el del chat ningún mensaje se modera hasta el día
  siguiente (queda PENDING, nunca ALLOW). Ajustarlos con el volumen real en cuanto se mida. La cola tiene el suyo
  para poder rescatar los PENDING aunque el del chat se agote.
- **Breaker**: el del gateway (`llm.gateway.resilience.*`, compartido con el tutor). `llm.moderation.resilience.*` deja
  de aplicar, salvo `call-timeout-ms`. En HALF_OPEN el gateway permite 1 llamada de prueba (el breaker anterior, 3):
  con varios mensajes a la vez, los que no obtienen el permiso pasan al siguiente proveedor del Round Robin.
  **Pendiente:** medir latencia y aperturas del breaker en staging. El breaker siempre está activo con la
  configuración del servicio; solo queda deshabilitado con `GatewayExecutor.disabled()` (pruebas), y ahí ningún
  proveedor figura caído.
- **Precios legacy**: `llm.gateway.pricing.usd-per-1k-tokens` necesita una entrada por cada clave de la tabla; sin precio el
  costo se registra en 0. `openai-moderation*` es `0.0` a propósito: se asume gratuita la API de moderaciones de
  OpenAI. **Pendiente:** confirmarlo contra la facturación de la cuenta.
  Con observación durable se usa exclusivamente el snapshot de AiModelPricePort para el proveedor/modelo
  real del adapter. Ausencia de precio deja cost_usd NULL, incluso para omni: la presunción legacy de
  gratuidad no se convierte en precio físico probado. Tokens ausentes/parciales no se inventan.
- **Panel y métrica**: `llm.moderation.breaker.state` y el panel del Round Robin leen el breaker del chat del gateway
  sin consumir permisos; un breaker abierto cuya espera venció figura `HALF_OPEN`. Los breakers de la cola y del lote
  no aparecen en el panel.
- **Corridas en lote detenidas** (`stopped_reason`): el contrato no cambia. Un 429 es `RATE_LIMITED`; el presupuesto
  del lote agotado, el breaker abierto y cualquier otra falla son `PROVIDER_DOWN`. El motivo real queda en el log del
  servicio y en `ai_call_log` (`BUDGET_EXCEEDED`, `BREAKER_OPEN`).
- **Reversión**: hay dos niveles.
  1. **Apagar el flag** (`LLM_MODERATION_VIA_GATEWAY=false`) es el rollback normal: no cambia código y deja de escribir
     filas nuevas. Las filas `SOCIAL_MODERATION*` ya escritas se siguen leyendo bien, porque el código las conoce.
  2. **Volver a una versión del servicio anterior a este cambio** rompe la lectura de `ai_call_log`: el código viejo no
     conoce esas funciones y `ModelFunction.valueOf` falla en `/usage/calls` y en las consultas de consumo. Antes de
     desplegar una versión anterior hay que decidir con el dueño de los datos qué hacer con esas filas (exportarlas y
     quitarlas, o desplegar primero una versión que las tolere). Esto no se puede resolver desde este cambio, porque el
     código que falla es el viejo.
