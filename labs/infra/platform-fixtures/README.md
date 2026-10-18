# platform-fixtures

Simulador de datos externos del laboratorio: usuarios, roles, sesiones de laboratorio,
cursos, cohortes y membresías, más una emisión M2M local para clientes fixture.
Solo simula; no valida JWT. La identidad llega en `X-User-Id` desde el simulador de Gateway.

## Endpoints

| Método | Path | Descripción |
|---|---|---|
| GET | `/api/course/course-cohorts/me` | Cohortes del usuario de `X-User-Id`. |
| GET | `/api/course/course-cohorts/{id}/membership?user_id=` | `role`, `cohort_status`, `can_read`, `can_write`. |
| POST | `/api/users/public/auth/token` | JWT HS256 de laboratorio (`client_credentials`), firmado con `FAKE_GATEWAY_JWT_SECRET`. Cada cliente solo puede pedir su audiencia y sus scopes (401 credenciales inválidas, 403 audiencia o scope no asignados). |

Semántica de permisos: `GESTOR` y `PROFESSOR` pueden leer y escribir; `PROFESSOR_READ_ONLY` solo leer.
Errores en RFC 7807 (`application/problem+json`).

## Verificación

```bash
./mvnw -pl labs/infra/platform-fixtures -am clean verify
./mvnw -pl labs/infra/platform-fixtures jacoco:report
```

## Levantar en lab (sin puertos publicados)

```bash
./mvnw -pl labs/infra/platform-fixtures -am package -DskipTests
docker compose -f labs/infra/platform-fixtures/compose.yaml up -d --build
docker compose -f labs/infra/platform-fixtures/compose.yaml logs -f platform-fixtures
```

La red `fixtures-net` es `internal: true` y no hay `ports:`. Solo los contenedores que se
unan a esa red (por ejemplo, el simulador de Gateway) pueden llegar al servicio.

Las credenciales M2M son fixture de laboratorio definidas en `application.yml` y sobreescribibles
con `FIXTURES_M2M_CLIENT_SECRET` (y `FIXTURES_M2M_<CLIENTE>_SECRET` para el resto de clientes). El
secreto HS256 es el mismo que el del fake-gateway. No son secretos reales.

## Clientes M2M fixture

Todos los tokens se emiten con audiencia fija por cliente. Los secretos indicados son credenciales
ficticias de laboratorio; cada secreto se puede sobreescribir con la variable indicada.

| Cliente | Audiencia | Scopes permitidos | Variable del secreto |
|---|---|---|---|
| `llm-service` | `course-service` | `course.enrollment.read` | `FIXTURES_M2M_CLIENT_SECRET` |
| `chat-service` | `llm-service` | `moderation:decide`, `llm.agent.mention` | `FIXTURES_M2M_CHAT_SERVICE_SECRET` |
| `admin-service` | `llm-service` | `llm.golden-set.manage`, `llm.generator.manage`, `llm.model-assignment.manage` | `FIXTURES_M2M_ADMIN_SERVICE_SECRET` |
| `practical-challenge-service` | `llm-service` | `llm.tutor.interact` | `FIXTURES_M2M_PRACTICAL_CHALLENGE_SERVICE_SECRET` |
| `practice-service` | `llm-service` | `llm.evaluation.read`, `llm.tutor.interact`, `llm.rag.query` | `FIXTURES_M2M_PRACTICE_SERVICE_SECRET` |

`practice-service` representa los flujos de clase C: lectura de evaluación, tutor y consulta RAG.
El tutor usa `practical-challenge-service` como default en `compose.yaml`; el cliente separado
`practice-service` conserva el contrato de autorización del servicio y los scopes que ese flujo
requiere.
