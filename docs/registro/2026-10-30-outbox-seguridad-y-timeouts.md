# Outbox, bypass de desarrollo y timeouts HTTP

Base: `origin/develop`, commit `00a5900dcf1530123f5c9f237d91eca9bf95ffae`.
Rama: `fix/llm-review-hardening`.

## Outbox

El poll obtiene hasta 50 candidatos, ordenados por `created_at, event_id`.
Cada candidato se vuelve a comprobar y bloquear con `FOR UPDATE SKIP LOCKED`
dentro de su propia transacción `REQUIRES_NEW`. No se envía si otra réplica
lo tiene bloqueado, si ya se publicó o si existe una fila válida anterior
pendiente del mismo tópico y clave. Claves distintas pueden avanzar.

La misma transacción espera la confirmación de Kafka y actualiza `published_at`.
No hay callbacks que escriban después de liberar el bloqueo. Un fallo de envío
registra el intento y termina el poll, evitando esperar un timeout por cada una
de las 50 filas cuando el broker está caído. El siguiente poll vuelve a intentar.
Un payload corrupto se aparta con el mecanismo existente y permite continuar.

La entrega sigue siendo al menos una vez: una caída entre la confirmación del
broker y el commit de PostgreSQL puede reenviar el evento con el mismo `event_id`.
También un timeout puede dejar incierto el resultado del envío. Los consumidores
deben deduplicar por `event_id`; no se promete entrega exactamente una vez.

| Variable | Predeterminado | Propósito |
|---|---:|---|
| `LLM_KAFKA_OUTBOX_SEND_TIMEOUT_MS` | 5000 | Espera de confirmación tras retornar `send` |
| `KAFKA_PRODUCER_MAX_BLOCK_MS` | 1500 | Espera por metadatos o buffer dentro de `send` |
| `KAFKA_PRODUCER_DELIVERY_TIMEOUT_MS` | 5000 | Plazo de entrega del productor |
| `KAFKA_PRODUCER_REQUEST_TIMEOUT_MS` | 3000 | Plazo de una petición al broker |

Los límites del productor deben conservar una configuración compatible con
`request.timeout.ms` y `linger.ms`. La conexión JDBC queda ocupada durante el
envío de una fila; los plazos acotan esa ocupación.

## Bypass unsigned bearer

`UnsignedBearerProfileGuard` aborta el arranque con
`app.security.trust-unsigned-bearer=true` si `dev` no está activo o si `prod`
está activo. La combinación `dev,prod` también se rechaza. El valor apagado
permite arrancar en cualquier perfil.

No se reemplaza la identidad del Gateway ni se agregan validadores JWT locales.
Se conservan los permisos, scopes, audiencias y verificaciones de organización
de develop. El guard protege la propiedad compartida por el filtro y moderación.

## HTTP

Se usa el `RestClient.Builder` autoconfigurado por Spring Boot con un
`RestClientCustomizer` de transporte. Así se conservan los customizers de
observabilidad y cada inyección recibe un builder independiente. Los clientes
modificados clonan el builder antes de personalizarlo.

| Variable | Predeterminado |
|---|---:|
| `APP_HTTP_CONNECT_TIMEOUT_MS` | 1500 |
| `APP_HTTP_READ_TIMEOUT_MS` | 3000 |

Los valores deben ser positivos. No se siguen redirecciones automáticamente.
Los clientes que ya establecen su propia request factory conservan sus límites:
por ejemplo, Backoffice y el emisor de tokens ya tenían 1500 ms. No se agregan
reintentos HTTP automáticos.

## Alcance

No se modifican tablas, migraciones, dependencias ni esquemas OpenAPI/AsyncAPI.
El techo económico, la activación por bolsa, la política de reintentos F5 y
Docker quedan sujetos a sus decisiones funcionales o de despliegue separadas.
Las referencias de `.skill-hub` se sincronizan con el catálogo oficial.

## Validación

- `mvnw.cmd clean compile`: aprobado con Java 21.
- Pruebas focalizadas finales: 80 casos aprobados, sin fallos, errores ni omisiones.
  Incluyen `UnsignedBearerProfileGuardTest`, `HttpClientConfigTest`,
  `EventOutboxRepositoryTest`, `EventOutboxRelayPublishPendingTest`,
  `EventOutboxRelayEnvelopeTest`, `GatewayChallengeListClientTest`,
  `GatewayCourseSectionsClientTest`, `GatewayCoursesMembershipClientTest`
  y `BackofficeParameterClientTest`.
- Integración focalizada: dos casos de `EventOutboxConcurrencyIT` contra
  PostgreSQL 16/pgvector real y seis de `EventOutboxKafkaFlowIT` con Kafka
  embebido aprobados. Comprueban exclusión entre réplicas, orden por clave,
  avance de otra clave, reintento tras fallo y publicación del envelope.
- `mvnw.cmd checkstyle:check`: aprobado sin infracciones.
- `mvnw.cmd pmd:check`: aprobado.
- `git diff --check -- app docs/registro/2026-10-30-outbox-seguridad-y-timeouts.md`:
  aprobado. El chequeo que incluye `.skill-hub` señala espacios finales y
  líneas vacías de los Markdown oficiales recibidos del catálogo; esas copias
  se conservan literalmente, sin editar las convenciones a mano.
