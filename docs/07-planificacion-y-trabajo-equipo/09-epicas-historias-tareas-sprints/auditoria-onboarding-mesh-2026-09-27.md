# Auditoría de onboarding al mesh compartido — `llm-service` (2026-09-27)

Rama: `feature/onboarding-api-gateway`. Sesión de cierre del onboarding al API Gateway
(skills `integrate-micro-gateway` / `levantar-micro` de `tpi-system-compose`), iniciada
a partir del pedido de Identity de completar el circuito de punta a punta.

## Estado al empezar

La integración con el gateway ya estaba ~90% implementada de un pase anterior
(`pom.xml`, `application.yml`, `GatewayIdentityFilter`, `SecurityConfig`,
`HttpClientConfig`, `JwksRefreshJob`, `GatewayIdentitySupport`, `RequestCorrelationFilter`,
y dos controladores de diagnóstico en español). No hacía falta reimplementar nada de
cero, solo cerrar gaps puntuales.

## Cambios de código aplicados (commiteados en esta rama)

1. **Mapping HTTP literal corregido** — `EvaluatorSkillsController` usaba
   `@RequestMapping("/api/llm")` en vez de `${app.api.private-path}` (regla bloqueante
   de la skill; también rompía el registro correcto en el gateway).
2. **Renombrado a inglés (autorizado explícitamente por el usuario, incluye cambio de
   contrato HTTP)**:
   - `GatewayProbeController` → `GatewayDiagnosticsController` (`/quien-soy` → `/whoami`,
     `/interno` → `/internal`, claves de respuesta `servicio`/`headersRecibidos` →
     `service`/`receivedHeaders`).
   - `JwksEstadoController` → `JwksStatusController` (`/jwks-estado` → `/jwks-status`,
     claves `resultado`/`actualizadoEn` → `result`/`updatedAt`).
   - `JwksRefreshJob` y su record `Estado` quedaron **sin tocar** (fuera de alcance,
     decisión explícita del usuario) — el controller traduce las claves al construir
     la respuesta, sin renombrar el job.
   - Se agregó `JwksStatusControllerTest` (gap de cobertura: el controller no tenía
     test propio).
3. **Docs actualizadas**: `docs/contracts/COBERTURA-DE-CONTRATOS.md` y
   `reporte-integracion-gateway.md` con los nuevos paths en inglés.
4. **Bug real de datasource, encontrado al levantar el micro** — la plantilla del
   equipo (`tpi-system-compose`) inyecta `DB_URL`/`DB_USER`/`DB_PASSWORD` al contenedor,
   pero `application.yml` solo leía `SPRING_DATASOURCE_*` (nadie las seteaba → caía a
   `localhost:5432` y el micro no arrancaba). Fix con fallback en cascada:
   `${DB_URL:${SPRING_DATASOURCE_URL:jdbc:postgresql://localhost:5432/llm}}` (ídem
   `DB_USER`/`DB_PASSWORD`). Autorizado explícitamente (toca config de infraestructura).
5. **Contraseñas hardcodeadas eliminadas de archivos versionados** (a pedido del
   usuario): `compose.yaml`, `compose.server.yaml`, `compose.mesh.yaml` y
   `compose.shadow.yaml` tenían `POSTGRES_PASSWORD: llm` / `SPRING_DATASOURCE_PASSWORD: llm`
   en texto plano. Ahora requieren `${SPRING_DATASOURCE_PASSWORD:?...}` desde `.env`
   (ya está en `.gitignore`), sin default débil. `.env.example` actualizado para no
   documentar `llm` como valor de contraseña. Se generaron localmente (no commiteados)
   un `.env` de raíz y un `.tpi/platform/.env` con contraseñas fuertes
   (`openssl rand -base64 24`).

## `tpi-integration.yml` generado (no commiteado: el issue de onboarding no se abrió)

```yaml
llm-service:
  segment: llm
  port: 8084
  team: llm
  database: postgres
  offers: [llm.golden-set.manage, llm.rubric-template.manage, llm.institutional-calibration.manage, llm.tutor.interact, llm.rag.query, moderation:decide]
```

Nota: `reporte-integracion-gateway.md` (del pase anterior) todavía documenta el puerto
`8086` — quedó desactualizado frente al `8084` acordado para el registro de plataforma
en esta sesión. `8086` sigue siendo el default de `SERVER_PORT` para desarrollo local
fuera del mesh (`compose.yaml`), son dos contextos distintos a propósito.

## Gate de calidad (CLAUDE.md) — todo verde

| Comando | Resultado |
|---|---|
| Grep bloqueante `@\w+Mapping(...)"/api/` | 0 coincidencias |
| `./mvnw clean compile` | BUILD SUCCESS |
| Tests focalizados (`GatewayDiagnosticsControllerTest`, `JwksStatusControllerTest`) | 4/4 OK |
| `./mvnw verify` | Checkstyle 0 violaciones · PMD sin hallazgos · 112 tests, 0 fallos · jacoco check cumplido |
| `./mvnw jacoco:report` | 95% instrucciones, 81% branches (mínimo exigido: 90%) |
| `git diff --check` | sin problemas de whitespace |

## Bloqueante encontrado al levantar el micro contra el mesh — sin resolver

`.tpi/platform/up.sh mesh` + `verify.sh mesh`: el contenedor `llm-service` entra en
crash-loop durante la migración Flyway `V28__tutor_conversations_and_rag.sql`:

```
ERROR: extension "vector" is not available
Could not open extension control file ".../vector.control": No such file or directory
```

**Causa:** la plantilla compartida de DB del equipo (`tpi-system-compose/team/db/postgres.yml`)
usa la imagen genérica `postgres:16-alpine`, que no trae `pgvector`. `llm-service`
necesita `pgvector` para RAG (por eso su `compose.yaml` local usa
`pgvector/pgvector:pg16`, no la imagen genérica). `docs/mesh.md` del repo compartido no
documenta ningún mecanismo para pedir una imagen de DB distinta por servicio.

**Esto es un gap de la plantilla compartida, no de este repo.** Por decisión del
usuario, se frena acá sin parchear localmente `.tpi/platform/db/postgres.yml` (un
parche local no persiste: `up.sh`/Step 1 de la skill vuelve a traer el template fresco
en cada re-sync).

**Estado de la verificación al momento de frenar:**
- ✅ Sidecar de mesh (Tailscale): IP de tailnet asignada, sidecar healthy.
- ✅ `llm-db` (contenedor propio del micro): levantado, healthy, aceptando conexiones
  (el fix del punto 4 funcionó — la migración avanza hasta V28, no falla por
  conectividad).
- ❌ `llm-service`: crash-loop en Flyway V28 por falta de `pgvector` → nunca queda
  healthy → nunca se registra en Eureka → round-trip contra el gateway no se pudo
  completar (`jwks-status`, `whoami`, `ping` no alcanzables).
- El issue de onboarding en `2026-P4-BE/tpi-system-compose` **no se abrió**.

## Próximos pasos

1. Plantear a Identity/equipo de infraestructura el gap de `pgvector` en el template
   compartido (imagen custom por servicio, o base `pgvector/pgvector` en el template
   genérico) — antes o junto con el issue de onboarding.
2. Una vez resuelto, repetir `.tpi/platform/up.sh mesh` (Step 1 de la skill primero,
   por si el template cambió) y `verify.sh mesh` hasta verde (o hasta que el único FAIL
   restante sea el 404 esperado en la ruta pública, previo al merge del PR de registro).
3. Recién ahí completar el round-trip (`scripts/test-round-trip.sh` de
   `integrate-micro-gateway`, sin overrides — los paths ya son `whoami`/`internal` en
   inglés) y abrir el issue de onboarding con el `tpi-integration.yml` de este documento
   (actualizar el puerto a `8084` si se vuelve a generar).
