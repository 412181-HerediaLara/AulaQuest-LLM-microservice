# Moderación: vista general (EP-08)

> **Puerta de entrada al moderador.** Explica qué hace, cómo se arma y dónde está el detalle de cada
> parte. Actualización de robustez **2026-10-24**, base `6f688727` y migración V189. No reemplaza al contrato ni a los documentos de
> diseño: si algo difiere, mandan el contrato y el código.

## 1. En una frase

`llm-service` es la **segunda opinión** del chat: chat detecta con su diccionario un mensaje sospechoso (el
**candidato**), nos lo manda con hasta 3 mensajes de contexto y respondemos `ALLOW`, `BLOCK` o `PENDING` con
una severidad `LOW`/`MEDIUM`/`HIGH`. Guardamos la decisión **sin el texto** (solo su hash).

Lo que **no** es nuestro desde la definición del 2026-09-24: el diccionario y el filtro rápido, las
apelaciones, los incidentes, la revisión docente y la retención de evidencia. Todo eso es de chat; el código
del circuito humano no se utiliza en la ruta social. Persisten componentes legados activos para la moderación
interna de respuestas del agente; no deben confundirse con las apelaciones de Chat.

La [matriz técnica](../06-operacion-calidad-y-pruebas/moderacion-cierre-tecnico.md) documenta componentes,
flujos, estados, errores, pruebas y limitaciones. El [runbook](../06-operacion-calidad-y-pruebas/moderacion-runbook.md)
explica recuperación y economía; el [handoff](../contracts/equipos/moderacion-robustez-handoff.md) detalla
la compatibilidad con consumidores. `diagnostic_code` es opcional y no reemplaza ALLOW/BLOCK/PENDING.
UNKNOWN y agotamiento técnico sin evidencia nunca autorizan contenido. NO_AI y cuota interna explícita
conservan su política determinista. La cola utiliza token, generación, lease y correlación durable;
las transiciones terminales revalidan ownership y TTL antes de confirmar decisión/outbox.

Las estadísticas de incidentes y apelaciones pertenecen al circuito legado: no representan el volumen
total de candidatos sociales. Los contadores operativos usan dimensiones acotadas.

## 2. El recorrido de un candidato

```
chat: normaliza + diccionario
  ├─ sin coincidencia → publica; llm-service nunca lo ve
  └─ candidato → POST /api/llm/moderation/v1/decisions   (scope llm.moderation.decide)
        1. ¿ya decidí esta idempotency_key? → devuelvo la misma decisión, sin llamar a nadie
        2. el router elige proveedor (PRIORITY: safeguard primero, omni si falla) y salta los de breaker abierto
        3. el proveedor responde (puntaje o categoría)
        4. SeverityClassifier aplica la política vigente → ProviderVerdict (BAJA/MEDIA/ALTA)
        5. guardo la decisión (append-only, hash SHA-256 del texto)
     ← { decision, severity, category, decision_id, classifier_used, latency_ms }

si nadie respondió a tiempo (corte total 2,1 s):
  PENDING + trabajo en la cola de re-moderación (Postgres, SKIP LOCKED)
     → el worker reintenta (hasta 5, 5 s por proveedor)
        ├─ resuelve → decisión nueva que reemplaza al PENDING + evento MODERATION_DECISION_RESOLVED
        └─ se agota o pasan 24 h → evento MODERATION_DECISION_EXPIRED
```

**Regla de oro:** lo que no se pudo verificar nunca se aprueba por defecto; queda `PENDING` y chat no lo publica.

## 3. Las partes

| Parte | Qué hace | Dónde está el detalle |
|---|---|---|
| Contrato con chat | Endpoint, tiempos, eventos, vocabulario, matriz de fallos | [`CONTRATO-MODERACION-LLM-CHAT.md`](../contracts/CONTRATO-MODERACION-LLM-CHAT.md), OpenAPI [`llm-service-v1-moderacion.openapi.yaml`](../contracts/llm-service-v1-moderacion.openapi.yaml) 4.0.1, AsyncAPI [`llm-service.asyncapi.yaml`](../contracts/llm-service.asyncapi.yaml) |
| Proveedores y ruteo | Safeguard (`openai/gpt-oss-safeguard-20b` en Groq, id `llama-guard`) y omni (`omni-moderation-latest` de OpenAI); modo `PRIORITY` o `ROUND_ROBIN`; breaker y límite de tiempo por proveedor | §5 de este documento; contrato §4.2 |
| Traducción a severidad | Un solo lugar (`SeverityClassifier`) convierte la respuesta de cualquier proveedor en `ProviderVerdict` (MOD-H11) | [10 · Traducción por proveedor](10-moderacion-traduccion-por-proveedor.md) |
| Cola de re-moderación | `PENDING` → reintentos → `RESOLVED` o `EXPIRED` | Contrato §4 y §5.2 |
| Corpus editable | El ADMIN lista, busca, agrega, edita y borra casos; auditoría y versiones (MOD-H09) | [11 · Corpus editable](11-moderacion-corpus-editable.md), adenda [`EP-08-moderation-corpus-admin.md`](../contracts/adendas/EP-08-moderation-corpus-admin.md) |
| Golden coherente | El examen se deriva del corpus y se versiona; nunca se usa para calibrar (MOD-H12) | [12 · Golden coherente](12-moderacion-golden-coherente.md), adenda [`EP-08-moderation-golden-versions.md`](../contracts/adendas/EP-08-moderation-golden-versions.md) |
| Política versionada | Guardar, calibrar, examinar, activar sin reiniciar y volver atrás (MOD-H10a/b) | [16 · Política versionada](16-moderacion-politica-versionada.md) |
| Reversiones de chat | Cuenta como falso positivo cada bloqueo nuestro que chat revierte | §6 de este documento |
| Moderador fake | Perfil `moderacion-fake`: responde con las respuestas reales ya grabadas del corpus | [09 · Moderador fake](09-moderador-fake-moderacion-fake.md) |
| Demo del panel | Perfil `demo` + pantalla en `labs/angular/moderacion-demo`: consola, panel de IAs y pestañas Corpus y Política (MOD-H13a/b) | [13 · Guion de la demo](13-moderacion-guion-demo-panel.md), [`labs/angular/moderacion-demo/README.md`](../../labs/angular/moderacion-demo/README.md) |
| Medición del diccionario de chat | Script que mide el diccionario de chat contra el corpus antes de publicarlo | [`moderacion-corpus/README.md`](../contracts/moderacion-corpus/README.md) |
| Verificación manual | cURL del endpoint con éxito, idempotencia, `400` y `401` | [Runbook de verificación](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/sprints/sprint-4/runbook-verificacion-moderacion.md) |

## 4. El código

Todo vive en el vertical `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/`, con sus propias capas
(ver [estructura del backend](04-estructura-del-backend.md)). El consumidor de reversiones está en
`messaging/kafka/consumer/` porque comparte la deduplicación y la cola de mensajes inválidos del servicio.

| Capa | Piezas principales |
|---|---|
| `api/` | `ModerationDecisionController` (decisiones), `ModerationCorpusAdminController`, `ModerationGoldenAdminController`, `ModerationPolicyAdminController`, `ModerationPolicyCalibrationController`, `ModerationDemoConsoleController` (solo perfil `demo`); autorización en `ModerationGatewayAuthorization` (scope `llm.moderation.decide`) y `ModerationCorpusAuthorization` (ADMIN + `llm.moderation-corpus.manage`) |
| `application/` | `ModerationCandidateDecisionService` (caso de uso central), `ModerationRemoderationWorker` y `ModerationRemoderationExpiryWorker` (cola), `ModerationReversalService` (falsos positivos), servicios de corpus, golden y política |
| `domain/` | `RoundRobinModerationRouter`, `SeverityClassifier` / `ReloadableSeverityClassifier`, `ProviderVerdict`, `ModerationDecision`, `ModerationSeverity` (BAJA/MEDIA/ALTA en la base, LOW/MEDIUM/HIGH en el cable), `ModerationCategory`, reglas del corpus, golden y política; puertos en `domain/port/` |
| `infrastructure/` | Adapters `GroqSafeguardAdapter` y `OpenAiModerationAdapter`; `ReplayClassifiers` (perfil `moderacion-fake`) y `DemoModerationClassifiers` (perfil `demo`); breaker en `resilience/`; repositorios JDBC en `persistence/`; publicador de eventos en `messaging/` |

Tres tests de arquitectura en `app/src/test/java/.../architecture/` cuidan las reglas que no pueden romperse:

| Test | Regla |
|---|---|
| `ModerationDeterministicEngineRetiredTest` | El motor determinístico viejo (detectores, normalizador, degradación) no entra en ninguna decisión ni en la cola |
| `ModerationSeverityOnePlaceTest` | La severidad se calcula en un solo lugar; los adapters solo traducen |
| `ModerationGoldenNeverCalibratedTest` | Calibrar nunca recibe el golden |

### Migraciones

| Migración | Qué trae |
|---|---|
| `V30`–`V34` | Decisiones auditadas y el circuito humano viejo (apelaciones, resoluciones, retención). Las tablas quedan; el código que las usaba se borró en INT-06 |
| `V60` | Severidad y decisión que reemplaza a otra (`supersedes_id`) |
| `V61` | Cola de re-moderación |
| `V74` | Categoría en las decisiones |
| `V84`, `V85` | Corpus editable y segunda anotación (MOD-H09) |
| `V86` | Versiones del golden y resultados de examen (MOD-H12) |
| `V95` | Versiones y activaciones de la política (MOD-H10a) |
| `V96` | Caché de respuestas de los proveedores (MOD-H10b) |
| `V140` | Índice sobre `incident_id`, la columna donde se guarda el `decision_id` público; lo usa el consumidor de reversiones |

## 5. Configuración que cambia el comportamiento

Todo bajo `llm.moderation` en `app/src/main/resources/application.yml`. Las API keys solo por variables de
entorno (`LLM_MODERATION_LLAMA_GUARD_API_KEY`, `LLM_MODERATION_OMNI_API_KEY`), nunca en código ni en logs.

| Clave | Valor por defecto | Para qué |
|---|---|---|
| `required-scope` | `llm.moderation.decide` | Scope que exige el endpoint de decisiones |
| `routing.mode` | `PRIORITY` | `PRIORITY`: decide el primero del orden y el resto es respaldo. `ROUND_ROBIN`: se turnan |
| `routing.order` | `llama-guard, omni-moderation` | Safeguard primero, omni de respaldo |
| `timeout-ms` | 2100 | Corte total del pedido; después responde `PENDING` (chat espera 2,5 s) |
| `resilience.call-timeout-ms` | 1800 | Límite por proveedor en línea |
| `resilience.minimum-calls` / `failure-rate-threshold` / `open-wait-ms` | 5 / 50 % / 30000 | Cuándo abre el breaker y cuánto espera |
| `queue.call-timeout-ms` | 5000 | Límite por proveedor en la cola (no hay apuro) |
| `queue.max-attempts` / `queue.ttl` | 5 / 24 h | Reintentos y vencimiento de la cola |
| `classifiers.llama-guard.enabled` | `true` | Sin key no se registra y decide omni solo |
| `severity.providers.*` / `severity.categories.*` | ver el `yml` | Política inicial. Rige solo mientras la base no tenga una política activa (MOD-H10a) |
| `policy.refresh-delay-ms` | 30000 | Cada cuánto cada instancia relee la política activa |
| `policy.completion.calls-per-minute.llama-guard` | 2 | Ritmo al completar respuestas con la key gratuita de Groq |

Los perfiles cambian los proveedores, no el flujo: `moderacion-fake` contesta con respuestas grabadas y `demo`
usa IAs simuladas con frases fijas y `ROUND_ROBIN`.

## 6. Reversiones de chat como falsos positivos

Cuando un docente o ADMIN revierte en chat un bloqueo nuestro (acepta una apelación o libera el mensaje),
chat publica `MODERATION_DECISION_REVERSED` en el tópico `chat.events` (contrato §5.3). Lo usamos **solo para
medir**: nunca cambia ni reabre una decisión y no guarda texto.

```
chat.events ── MODERATION_DECISION_REVERSED ──► ModerationReversalListener   (grupo tema-07-llm-service-group)
   1. ignora cualquier otro evento de chat.events
   2. valida envelope, headers (traceparent, X-Request-Id) y producer = tema-11-chat
        └─ inválido → event_dead_letter, sin bloquear la partición
   3. deduplica por event_id
   4. ModerationReversalService.record(decision_id)
        ├─ no existe la decisión → se descarta y se registra en el log
        ├─ no es un BLOCK         → se descarta y se registra en el log
        └─ es un BLOCK            → suma 1 a llm.moderation.false_positive{provider, severity}
                                    (recién cuando confirma la transacción, para no contar dos veces)
```

El `decision_id` es el de la decisión **final** (la que chat recibió en la respuesta o en `RESOLVED`). El
consumidor está declarado en la AsyncAPI; el índice `V140` hace barata la búsqueda por `decision_id`.

## 7. Estado y pendientes

- **El código de `llm-service` está completo en `develop`** para el contrato 4.0.1: decisiones, cola,
  eventos, parte configurable, reversiones y demo.
- **La integración con chat todavía no corrió en producción.** Lo que falta de cada lado, en orden, está en el
  [plan de integración](../contracts/moderacion-plan-integracion.md) (estado al 2026-10-15).
- **Diccionario de chat:** con el diccionario desplegado solo 3 de los 160 casos del corpus llegan a nosotros;
  la medición está en [`moderacion-corpus/README.md`](../contracts/moderacion-corpus/README.md).
- **Política versionada:** la vista previa no avisa discrepancias de categoría ni categorías sin cobertura
  (decidido en el diseño, no implementado). Ver [16 · §9](16-moderacion-politica-versionada.md#9-lo-que-no-hace).

## 8. Historias

Las fichas de MOD-H01 a MOD-H07 y MOD-TEC, y lo que pasó con las historias viejas, están en
[`historias/ep-08/`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-08/README.md).
La parte configurable (MOD-H09 a MOD-H13) no tiene ficha en el repo: su diseño está en los documentos 11, 12,
13 y 16 de esta carpeta y su seguimiento en Taiga.
