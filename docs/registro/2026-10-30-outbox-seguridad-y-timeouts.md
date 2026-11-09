# Outbox, bypass de desarrollo y timeouts HTTP

Base: `origin/develop`, commit `2d94d5a47b4ff3ede7d737c85f8207fcc93d291b`.
Rama: `fix/llm-review-hardening`.

## Outbox

El poll obtiene hasta 50 candidatos, ordenados por `created_at, event_id`.
Cada candidato se vuelve a comprobar y bloquear con `FOR UPDATE SKIP LOCKED`
dentro de su propia transacción `REQUIRES_NEW`. No se envía si otra réplica
lo tiene bloqueado, si ya se publicó o si existe una fila válida anterior
pendiente del mismo tópico y clave. Claves distintas pueden avanzar.

La misma transacción espera la confirmación de Kafka y actualiza `published_at`.
No hay callbacks que escriban después de liberar el bloqueo. Un fallo transitorio
registra el intento y termina el poll, evitando esperar un timeout por cada una
de las 50 filas cuando el broker está caído. El siguiente poll vuelve a intentar.
El poll usa un scheduler propio. Un payload corrupto o un rechazo permanente
de Kafka se aparta para revisión manual y las demás filas pueden avanzar.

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
El guard se carga en el arranque completo. Los slices `@WebMvcTest` solo
lo ejecutan si lo importan explícitamente.

No se reemplaza la identidad del Gateway ni se agregan validadores JWT locales.
Se conservan los permisos, scopes, audiencias y verificaciones de organización
de develop. El guard protege la propiedad compartida por el filtro y moderación.

## HTTP

Se usa el `RestClient.Builder` autoconfigurado por Spring Boot con un
`RestClientCustomizer` de transporte. Así se conservan los customizers de
observabilidad y cada inyección recibe un builder independiente.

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
La sincronización del espejo `.skill-hub` queda fuera de este PR: `develop` conserva su versión. Los esquemas vigentes siguen en `docs/contracts`.

## Validación previa a la actualización de la rama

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

El primer merge del hardening con `develop` en `2d94d5a47` también pasó
`mvnw.cmd -B verify` completo con 12.435 casos reportados, 49 omitidos y
96,09 % de cobertura de líneas de `llm-service`. Esa evidencia corresponde
al código anterior a los ajustes de esta revisión.

Sobre `develop` en `8a8680c7e` y con los ajustes de revisión, pasaron
82 tests unitarios y 12 de integración seleccionados, además de Checkstyle,
PMD y `git diff --check`. La corrida focalizada duró 9 min 42 s y no
reemplaza el `verify` completo ni su medición de cobertura.
