# Tema 05 — Desafíos Prácticos — pendientes

> Este documento es la fuente completa de lo pendiente con Tema 05. Antecedentes:
> 17 §7.3 (N1, N3),
> [08 B-1](../../../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md), [20-backlog-y-sprints.md](../../01-backlog-y-sprints.md) E12-02.
> Lo que se le entrega a Tema 05 para integrar: [`llm-service-contrato-para-desafios-practicos.md`](../../../contracts/equipos/llm-service-contrato-para-desafios-practicos.md).

## 🟡 Solución esperada del desafío — decidido de nuestro lado, falta que lo confirmen

Sin la solución esperada, el guardarraíl anti-fuga (RF-IA-20) solo detecta bloques de código largos.

**Decisión (2026-09-19):** Tema 05 la manda, opcional, en el campo `expectedSolution` del request
del tutor. Es implementación en el servicio y contrato en el OpenAPI: se usa solo en memoria, no se
persiste, loguea, audita ni devuelve. Reemplaza la propuesta anterior de que la pidiéramos nosotros
por `GET .../expected-solution` (que exigía un cliente y credenciales hacia Tema 05).

**Falta:** que Tema 05 confirme que acepta mandarla. Si prefieren otro camino es un cambio de contrato
y hay que decidirlo antes de integrar. Mejora futura sin cambio de contrato: comparar por similitud
(umbral del 70%, PAR-11) en vez de coincidencia literal.

## 🔴 Cruzado — evento de ediciones y ejecuciones de tests del IDE

Alimenta el 30% del score (dimensión autonomía). Si no se pide ahora, no va a existir.

**Sin decidir:** si la fuente es Tema 05 (IDE) o Tema 06 (sandbox de ejecución) —
`11-glosario-y-metadata.md` deja explícito que puede ser cualquiera de los dos y no está
resuelto.

## 🟡 Nuevo — cómo le reenvían ustedes el resultado a Tema 03

Nosotros les entregamos el score por evento Kafka (`score_de_ia_calculado`, ver
[`contratos.md`](contratos.md)) — pero qué usan para que Tema 03 aplique el modificador de XP
(evento propio suyo, llamada HTTP, lo que sea) es una definición entre ustedes y Tema 03, no algo
que nosotros necesitemos cerrar. Se anota acá porque es la pieza que le faltaba a
I-04 para
cerrarse del todo: de nuestro lado ya no hay cuatro caminos, hay uno (a ustedes); el salto de
ustedes a Tema 03 queda fuera de nuestro contrato.

## 🟡 Interno, en desarrollo — streaming SSE del tutor

**Hoy NO implementado.** El código actual (EP-05) solo tiene el camino síncrono completo con
guardarraíles; streaming quedó fuera de esta pasada
(`docs/estado-implementacion/ep-05/README.md`).

El contrato ya está escrito y listo para fusionar:
[`llm-service-v1-tutor-sse-adenda.md`](../../../contracts/llm-service-tutor-interactions-stream-propuesta.md)
(patrón Buffer Interceptor, eventos `token`/`hold`/`segment`/`blocked`/`done`/`error`). Pero
**no se fusiona al contrato vigente hasta que se cierre I-10** (streaming: propagar o revertir
la decisión en el resto de los documentos) **y Tema 05 acuerde consumir SSE**.

Por eso, aunque sea trabajo nuestro, hay que avisarles antes de construirlo — no es un cambio
que se pueda lanzar sin que el otro lado sepa que va a dejar de recibir una respuesta completa
de una sola vez.

**Nota aparte, sin bloquear esta conversación:** tampoco existe todavía una ficha de historia
formal para EP-05 (`docs/historias/ep-05/` no existe hoy) — el código se adelantó a la ficha,
igual que pasó con golden set/calibración. Se anota acá como contexto, no como algo que
dependa de Tema 05.

## 🟡 Nuevo — UX del tutor `unavailable`

Sin acordar: qué le mostramos al alumno cuando el tutor agota la escalera de degradación y
responde `state: unavailable`. No hay copy, ni pantalla, ni reintento sugerido definidos. Surge
al documentar resiliencia en `contratos.md` — no bloquea código, pero sí a Front End para armar
la pantalla 1.

## Colisión de vocabulario

"Umbral 70%" significa cosas distintas para cada equipo: para nosotros es el piso de similitud
del guardarraíl anti-fuga; para Tema 05 es el umbral de originalidad entre entregas de
alumnos. Ver [transversales del README](../README.md#glosario-de-colisiones-de-vocabulario) y
[`11-glosario-y-metadata.md`](../../../00-gobierno-y-evolucion/03-glosario-y-metadata.md).

## 🔴 Kafka — contrato de `practice-events` a cerrar (2026-09-19)

Al revisar [`llm-service.asyncapi.yaml`](../../../contracts/llm-service.asyncapi.yaml) v2.0.0 contra el código
(`PracticeAttemptClosedListener`) quedan estas preguntas para Tema 05. Es la lista de arranque:
se agregan acá todos los temas nuevos que salgan de la charla.

- [ ] **Message Key de `practice-events`:** la define el productor y hoy figura "Pendiente" en el
  AsyncAPI. Confirmar qué usan (¿`attemptId`? ¿`courseCohortId`?) y el orden que garantiza.
- [ ] **`AttemptClosed` — campos y versión:** confirmar `attemptId`, `courseCohortId`, `learnerId`,
  `transcript` (forma de cada mensaje del transcript, tamaño máximo). El estándar del PDF no tiene `eventVersion`.
- [ ] **Topic y `eventType` de nuestros eventos de score:** hoy publicamos en `evaluation-events`
  (`SCORE_CALCULATED` / `SCORE_DEFERRED`). El nombre del tópico es **provisorio**: lo asigna Notificaciones
  (los grupos no crean tópicos). Confirmar que consumen ese tópico y que el `eventType` les sirve.
- [ ] **Payload de `ScoreCalculated` / `ScoreDeferred`:** ya está en el AsyncAPI como **provisorio**
  (`score`, `dimensions`, `evaluator`, `rubricVersionId`; `reason` y `retryFrom` en el diferido).
  Falta que Tema 05 lo valide como consumidor.
- [ ] **Fuente del evento de ediciones/tests del IDE:** ¿Tema 05 o Tema 06 (sandbox)? Ya listado arriba;
  si es Tema 06 hay que sumarlos a la conversación.
- [ ] **Reintentos y dead-letter:** qué esperan que hagamos ante un `AttemptClosed` inválido o duplicado
  (hoy: idempotencia por `eventId` + tabla `event_dead_letter`, sin tópico `.dlt` porque no podemos crear
  tópicos) y quién revisa esos rechazos. **Propuesto el 2026-10-16:** cada rechazo se les avisa además con
  `ATTEMPT_CLOSED_REJECTED` en `llm.events` (AsyncAPI 9.8.0). Falta que confirmen que lo consumen, el enum de `reason_code`
  y que deduplican por `original_event_id`.
- [x] **Scope del tutor:** alineado a `llm.tutor.interact` (el registrado en el Gateway y el que exige el
  código). Se corrigieron los documentos que decían `llm.tutor.invoke`; hay que avisarle a Tema 05.
- [x] **Evaluador por Kafka (nuestro lado):** `PracticeAttemptClosedListener` ya dispara la evaluación
  contra el fake y publica `SCORE_CALCULATED`/`SCORE_DEFERRED` en `evaluation-events`
  (`AttemptEvaluationService`, con IT sobre Kafka embebido). Queda que Tema 05 valide el payload.
- [ ] **Cohorte → curso → rúbrica:** el evento trae `courseCohortId` y no hay mapa a curso, así que se
  evalúa siempre con la plantilla institucional. Definir de dónde sale la rúbrica activa del curso.
- [ ] **Nombres de topic:** `practice-events` y `evaluation-events` son nuestros y **provisorios**: según el estándar
  ([KAFKA_EVENT_STANDARD §4](../../../contracts/KAFKA_EVENT_STANDARD.md)) los grupos no crean tópicos y los asigna el
  grupo de Notificaciones. Pedírselos (ver [pendientes de Notificaciones](../notifications-service/pendientes.md), K1)
  y avisar a Tema 05 cuando los definan.
- [ ] **Entrega con el evaluador caído (LLM-EP06-H03):** confirmar que Tema 05 acepta la entrega y otorga
  XP base y monedas **sin esperar** nuestro puntaje (RF-IA-27 es lógica de producto de ellos, no nuestra), y
  que no bloquea si no publica o no recibe respuesta nuestra.
- [ ] **Quién reintenta un puntaje diferido:** hoy publicamos `SCORE_DEFERRED` con `retryFrom` y **nadie
  reintenta**. Propuesta (A): reintentamos nosotros y guardamos el intento hasta resolverlo. Alternativa (B):
  ustedes reenvían `ATTEMPT_CLOSED` desde `retryFrom`. En ambos casos deduplicaremos por `attemptId`, no solo
  por `eventId`. Decidir cuál.
- [ ] _(agregar acá lo que surja)_

## 🔴 Pedido al equipo del Gateway y de users-service (identidad y enrutamiento)

Tema 05 nos llama con un token de servicio `client_credentials` por el Gateway (receta en
[`llm-service-contrato-para-desafios-practicos.md`](../../../contracts/equipos/llm-service-contrato-para-desafios-practicos.md#2-cómo-arrancar-paso-a-paso)).

- [ ] **Identidad delegada (riesgo de 403 total):** el tutor exige `X-Delegated-User` y devuelve `403` sin
  él. Preguntar si el Gateway lo agrega cuando el token es de servicio puro (sin usuario). Si no,
  relajar `TutorGatewayAuthorization` (y evaluar lo mismo en `RagGatewayAuthorization`) para no exigirlo
  y tomar el `learnerId` del body. No cambia el contrato.
- [ ] **Alta de `practice-service`** como cliente en `users-service` con el scope `llm.tutor.interact`.
- [ ] **`GATEWAY_ALLOWLIST`:** agregar `llm-service` y recrear el Gateway (figura como acción pendiente en el
  [reporte de integración](../../09-epicas-historias-tareas-sprints/reporte-integracion-gateway.md)).
- [ ] **Host de la plataforma fuera de la red (2026-09-20):** `tpi-plataforma.tail767776.ts.net` no resuelve ni
  aparece entre los nodos de la tailnet `kron0800.github` (nuestro nodo entra como `tag:tpi`); el registro en
  Eureka falla. Pedir a quien administra la tailnet que verifique que el nodo exista y la ACL de `tag:tpi`.
  Se re-verifica con `scripts/verificar-mesh.sh`.
- [ ] **`APP_CLIENT_SECRET` de `llm-service`** (vacío en nuestro `.env`): hace falta solo si `llm-service` llama a
  otros servicios por el Gateway (p. ej. las notificaciones de moderación).

## 🔴 Pedido al grupo dueño del bus Kafka (Notificaciones; infraestructura, no contrato)

El PDF `KAFKA.pdf` fija el bus en `event-bus:29092` y dice que los grupos **no crean tópicos**: se los pide
al grupo de Notificaciones. Sin los tópicos asignados no podemos publicar ni consumir fuera de nuestro
compose local (`kafka-local:29092`).

- [ ] **Bootstrap servers** y alcance de red desde el contenedor de `llm-service` (red `tpi-platform`);
  se configuran con `KAFKA_BOOTSTRAP` (por defecto `event-bus:29092`).
- [ ] **Seguridad:** si el broker exige TLS o SASL, y las credenciales. Nuestra configuración no tiene
  nada de seguridad hoy (PLAINTEXT), hay que sumarlo.
- [ ] **Asignación de topics:** nosotros no los creamos (no hay `KafkaAdmin`) ni podemos pedir que existan
  por nuestra cuenta. Pedir a Notificaciones los tópicos para `practice-events`, `evaluation-events`,
  `moderation-events` y `calibration-events` (nombres hoy provisorios), con su cantidad de particiones,
  replicación y retención. **Ya no usamos `<topic>.dlt`**: el dead-letter es la tabla `event_dead_letter`.
- [ ] **Permisos (ACL), si hay:** escribir en nuestros topics, leer `practice-events` y usar el consumer
  group `llm-service`.
- [ ] **Ambientes:** cuál es el de pruebas de Tema 05 y cuál el de producción.

## 🟡 Repuesto — el adaptador `fake` volvió a existir (2026-09-27), falta reverificar

**Se repuso en código** (no se adoptó Groq como sustituto): nuevo módulo `provider-fake`
(`FakeProviderAdapter`, sin red ni credenciales) más un seed idempotente
(`FakeFunctionDefaultsSeed`) que asigna `tutor→fake-socratic-v1` / `evaluator→fake-evaluator-v1` la
primera vez que arranca el servicio, **solo si la función todavía no tiene nada asignado** (nunca pisa
una asignación real ya hecha). El tutor vuelve a responder con una pregunta socrática de plantilla
(cita las primeras palabras del prompt) y el evaluador con un puntaje determinístico por hash
(55-95) en las cinco dimensiones — igual que describía la guía original, no un sustituto con un
proveedor real.

**Gate de calidad corrido y verde (2026-09-27):** `./mvnw clean compile` ok; Checkstyle 0 violaciones;
PMD sin violaciones; **1159 unit tests + 113 integration tests, 0 fallos**; JaCoCo — *"All coverage
checks have been met"* (≥90%). Test focalizado de la clase nueva (`FakeFunctionDefaultsSeedTest`,
tres casos: no pisa asignaciones existentes, crea credencial+deployment cuando no hay nada, reutiliza
lo ya creado): 3/3 verde.

**No verificado todavía, a propósito:** un smoke test manual contra la instancia real del mesh. Se
intentó reconstruirla (`docker compose -f compose.mesh.yaml up -d --build`) para confirmarlo en vivo,
pero el contenedor real fue creado alguna vez bajo el nombre de proyecto Compose `llm-service` (no
`tup-llm`, el que infiere Compose desde esta carpeta), y el intento de reconstrucción chocó con eso
sin aplicar el cambio — **no rompió nada, el mesh sigue arriba, sano, con la imagen vieja (sin este
fix)**. No se reintentó para no arriesgar de nuevo una infraestructura compartida en el mismo día que
ya tuvo un incidente. Para aplicar el fix ahí: `docker compose -p llm-service -f compose.mesh.yaml up
-d --build` (el nombre de proyecto importa), cuando el dueño del mesh lo decida.

**Sigue pendiente:** actualizar `llm-service-contrato-para-desafios-practicos.md`, el SKILL de Tema 05
y el mensaje de integración para sacar el aviso de "roto" (ya no aplica: el bot fake volvió a existir
en el código) y volver a subir la revisión al Skill Hub.

Registro de cómo se detectó originalmente el bloqueante (2026-09-27, texto sin editar):

**Contradice lo de abajo y lo que dicen el contrato/skill/mensaje a Tema 05.** Verificado corriendo
`scripts/probar-bot-tutor.sh` y `scripts/probar-bot-evaluador.sh` contra una instancia nueva (y
reproducido también contra la instancia real del mesh, sin tocar su estado): con `function_model_config`
vacía (`select count(*) ...` → 0), el tutor devuelve siempre `state: unavailable` y el evaluador nunca
publica `SCORE_CALCULATED` (queda en `SCORE_DEFERRED`/no evalúa).

**Causa:** la migración `V26__provider_spi_modular_architecture.sql` (mergeada 2026-09-26,
`feat(tema-07): migrate llm-service with quality gates`) truncó `function_model_config` y le exige un
`model_deployment_id` real (FK a `model_deployments`); la semilla `tutor→fake`/`evaluator→fake` quedó
retirada (ver el propio comentario de `V29__seed_evaluator_function.sql`) y nada la reemplazó. Peor
aún: **ya no existe ninguna clase que implemente `AiProviderAdapter` para chat/tutor con proveedor
`fake`** (solo quedan `provider-openai-compatible`, `provider-anthropic`, `provider-gemini` — todos
reales; `FakeEmbeddingAdapter` sigue existiendo pero es solo para embeddings de RAG). El "bot fake"
que describen `llm-service-contrato-para-desafios-practicos.md`, el SKILL de Tema 05 y el mensaje de
integración **no es reproducible en el código actual**.

**Workaround probado parcialmente:** se puede asignar un deployment real de Groq (gratis, ya hay
`GROQ_API_KEY` en `.env`) a las funciones `tutor`/`evaluator` vía
`POST /api/llm/admin/provider-credentials` → `POST .../deployments` →
`PUT /api/llm/model-assignments/{function}` (headers `X-Principal-Type: service`,
`X-Service-Id: admin-service`, `X-Service-Scopes: llm.golden-set.manage`, `X-Delegated-User: <uuid>`,
`providerKey: openai-compatible`, `configuration.baseUrl: https://api.groq.com/openai/v1`,
`secrets.apiKey: <GROQ_API_KEY>`, `modelId: openai/gpt-oss-20b`). No se completó en este pase: escribir
una API key en el store de credenciales quedó bloqueado por la política de permisos de la sesión que lo
detectó (escritura en secret store); alguien con permiso tiene que correr esos tres calls a mano.

**Qué hay que decidir, no solo ejecutar:** ¿se repone un adaptador `fake` de verdad (nuevo módulo
`provider-fake` implementando `AiProviderAdapter`), o se adopta oficialmente "Tema 05 prueba contra
Groq gratis" como el nuevo modo de prueba? Cualquiera de las dos deja el contrato HTTP/Kafka intacto,
pero cambia lo que hoy dicen la guía, el SKILL y el mensaje de integración ("es el estado por defecto,
sin modelo real, gratis, sin configurar nada") — hay que actualizarlos según lo que se decida, y volver
a subir la revisión al Skill Hub.

## 🟢 Integración en modo test — como estaba pensada (ver bloqueante de arriba)

Tema 05 puede integrar el tutor (HTTP) y el evaluador (Kafka) contra el `fake` (sin modelo real) sin
cambios de contrato — **esto es lo documentado, no lo que hoy hace el código** (ver arriba).
Alcance y límites en la sección "Modo de prueba" de
[`tema-05-desafios-practicos.md`](../../../contracts/equipos/tema-05-desafios-practicos.md#modo-de-prueba--integrar-contra-el-tutor-sin-modelo-real-2026-09-19).
Falta que ellos confirmen que les sirve arrancar así — y antes que eso, falta arreglar el bloqueante.
