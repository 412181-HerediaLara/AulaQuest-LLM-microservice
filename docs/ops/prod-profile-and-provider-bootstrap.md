# Production profile and provider bootstrap

This runbook describes the operational boundary for the `prod` profile, the image
published by CI, and the first provider configuration after V26. It applies to
`compose.server.yaml` and `compose.mesh.yaml`; development, demo, test, and
workbench compose files keep their existing behavior.

## 1. Production configuration contract

`compose.server.yaml` fixes `SPRING_PROFILES_ACTIVE=prod` and never reads it from
`.env`. `compose.mesh.yaml` is the local mesh laboratory: its profile comes from
`.env` and defaults to `prod`, never `default`. Both compose files consume only the
published image `ghcr.io/2026-p4-be/tpi-llm`, and require an immutable
`LLM_IMAGE_TAG`. They do not provide a localhost URL, a default password, a fake
provider, or a mutable `latest` tag. Missing required values stop Compose before
any container is created; the error names the missing variable.

The following values belong in the deployment environment or in the platform's
secret injection mechanism. Do not commit a `.env` file and do not put an LLM API
key in Compose.

| Variable or file | Required production value | Purpose |
| --- | --- | --- |
| `LLM_IMAGE_TAG` | An exact `X.Y.Z` or CI SHA tag | Selects the image to deploy. |
| `POSTGRES_DB` | The database name selected for this instance | Initializes the PostgreSQL container. |
| `DB_URL` | The reachable PostgreSQL JDBC URL | Connects the production profile to its database. |
| `DB_USER` / `DB_PASSWORD` | The production database identity | PostgreSQL and Spring use the same identity. |
| `TS_AUTHKEY` | The Tailscale authentication value | Joins the mesh sidecar. |
| `TS_HOSTNAME` | The unique mesh hostname (server compose) | Identifies the server sidecar. `compose.mesh.yaml` keeps its documented `llm-service` hostname. |
| `VAULT_ADDR` | The reachable HTTPS Vault address | Connects to the platform Vault. |
| `.vault/role_id`, `.vault/secret_id`, `.vault/ca.pem` | Files provisioned out of band | AppRole authentication and TLS verification. Never commit them. |
| `LLM_CREDENTIALS_MASTER_KEY` | The existing migration key | Allows legacy `LOCAL` rows to migrate to Vault. Keep it until the migration is verified. |
| `LLM_VAULT_KV_MOUNT` / `LLM_VAULT_PATH_PREFIX` | The approved KV v2 mount and team path | Selects the service's Vault namespace. |
| `LLM_CREDENTIALS_CACHE_TTL` | The approved cache duration | Bounds the in-memory secret cache. |
| `EUREKA_URL` | The platform Eureka URL | Registers this service. |
| `GATEWAY_URL` / `JWKS_URL` | The platform Gateway and JWKS URLs | Routes M2M/user calls and validates identity metadata. |
| `APP_CLIENT_ID` / `APP_CLIENT_SECRET` | The registered `llm-service` M2M identity | Obtains renewable platform tokens. The secret is injected, never logged. |
| `LLM_USERS_BASE_URL` / `LLM_COURSES_BASE_URL` | The platform service URLs, normally through the Gateway | Resolves M2M tokens, memberships, and course permissions. |
| `LLM_CHALLENGES_BASE_URL` | The owning service URL, when the real adapter is available | Kept explicit even while challenge enablement is disabled. |
| `LLM_MODERATION_CONTEXTUAL_URL` / `LLM_MODERATION_OMNI_URL` | Approved moderation integration URLs | Required by the production configuration binding; keys still come from the approved secret path. |
| `LLM_GENERATOR_JOBS_ENABLED` | An explicit `true`/`false` decision | Keeps generation startup behavior intentional. |
| `KAFKA_BOOTSTRAP` / `LLM_KAFKA_ENABLED` | The broker endpoint and an explicit `true`/`false` decision | Makes event consumption/publication intentional in production. |

`GROQ_API_KEY` is intentionally rendered empty by the deployment compose. It is
not the provider bootstrap mechanism; an approved legacy migration must supply it
through separate platform secret wiring rather than editing this file. Provider
keys for new or course-scoped credentials are stored through the UI/API in Vault as
described below.

Calls to Courses always use the renewable client-credentials flow
(`APP_CLIENT_ID`, `APP_CLIENT_SECRET`, and `LLM_USERS_BASE_URL`); there is no
static token setting.

The deployment compose files also force `LLM_CREDENTIALS_STORE=vault` and
`LLM_GENERATOR_JOBS_PRODUCER=real`; `compose.server.yaml` also forces
`LLM_PROVIDER_FAKE_ENABLED=false` (the mesh laboratory reads it from `.env`,
default `false`). The
producer remains disabled unless the production application configuration enables
generation and supplies real material/provider assignments; when enabled, it must
never be changed to `simulated` or `demo` in a production environment.

Optional flags such as RAG/OCR, moderation integrations, quotas, and feature
switches must be set deliberately from the production configuration. A blank
optional API-key variable means that integration is unavailable; it is not a
license to add a key to the repository or to fall back to a fake implementation.

## 2. Provider bootstrap after V26

V26 intentionally removed provider credentials, deployments, and function model
assignments. A fresh production database can therefore migrate successfully while
having no usable model. That is expected: do not restore demo rows and do not add a
seed to make production appear healthy.

The recommended source of truth is the platform Vault plus the provider screens in
the UI/API, not environment variables:

1. Verify that `VAULT_ADDR`, the AppRole files, and the mounted CA are valid. The
   service must be able to authenticate to the KV v2 mount before a key is saved.
2. Start the exact image tag with `SPRING_PROFILES_ACTIVE=prod` and confirm the
   secret-store status through the authenticated Gateway path.
3. As an `ADMIN`, open the provider administration screen and create the global
   provider credential. For a course-scoped credential, use the course provider
   screen as an authorized active teacher or `ADMIN`. Submit the key only through
   the UI/API form; the service validates it with the selected adapter before
   persisting it.
4. Add the provider's model deployment(s), run the connection test, and assign a
   deployment to each function that the installation intends to use (for example,
   `TUTOR`, `EVALUATOR`, `EMBEDDING`, or `GENERATOR`). Keep the assignment global
   or course-scoped according to the cost and ownership decision.
5. Configure course overrides only for functions that support them. For evaluation,
   the deployed course calibration fixes its certified team; do not assume that
   changing a global assignment changes the team of an active calibration.
6. Confirm that the UI shows only the credential mask and Vault reference/status,
   never the key. A provider outage, missing assignment, or missing Vault secret
   must remain an actionable unavailable state rather than selecting a fake model.

The service stores provider secrets in Vault KV v2 and keeps only the reference,
version, mask, and public configuration in PostgreSQL. The AppRole belongs to this
service; operators must provision it out of band and must not copy its values into
this repository. The relevant design is ADR-027 and the provider contract in
`docs/contracts/llm-service.openapi.yaml`.

## 3. Challenge enablement while the real adapter is absent

There is no defined external challenge-enablement contract in `docs/contracts/` or
in the current adapter code. Until the owning service publishes that contract and
the real HTTP/event adapter is implemented, production must not register or call
`MockChallengeEnablementAdapter`. The feature is disabled/fail-closed in `prod`:
an activation request must return an unavailable/disabled result and must not
create a local assignment that looks like external enablement succeeded.

Do not invent an endpoint, event, authentication scope, or retry policy for this
boundary. The mock remains a development/test concern only; adding
`default`, `dev`, or another laboratory profile to the production compose is an
operational error.

## 4. Image tags and deployment

The `build-and-push` workflow runs on pushes to `main`. It reads the root Maven
version, removes a suffix such as `-SNAPSHOT`, validates the result as `X.Y.Z`,
and publishes exactly these tags:

```text
ghcr.io/2026-p4-be/tpi-llm:X.Y.Z
ghcr.io/2026-p4-be/tpi-llm:<12-character-git-sha>
```

For example, the current root version `0.0.1-SNAPSHOT` produces the immutable
version tag `0.0.1`; a release process should update the project version before
publishing a new release. There is no `latest` tag in the production contract.

Set the selected tag in the deployment environment, authenticate to GHCR using
the operator's package permission, and pull the image:

```bash
export LLM_IMAGE_TAG=0.0.1
docker login ghcr.io
docker compose -f compose.server.yaml config --quiet
docker compose -f compose.server.yaml pull
docker compose -f compose.server.yaml up -d
```

Use `compose.mesh.yaml` instead when the deployment is the Tailscale mesh. Keep the
same image tag and required production variables in either case. The command above
assumes the variables are already supplied by the deployment environment; it does
not write them to the repository.

## 5. Empty-database rehearsal

Run this rehearsal only in an isolated environment with disposable infrastructure,
never against the platform database. Use a unique Compose project and volume name,
provide all required variables through a temporary environment source, and use the
same immutable image tag that will be deployed.

First validate interpolation without starting containers:

```bash
docker compose -p llm-prod-empty -f compose.server.yaml config --quiet
```

Then start the isolated stack and wait for the application health endpoint. Inspect
the startup logs for the `prod` profile, the absence of fake/demo beans, successful
Flyway completion, and the expected Vault/provider availability state. Do not
expect a provider to work until the bootstrap in section 2 has been completed.

After startup, use a read-only database query through the disposable PostgreSQL
container to record counts for at least:

- `llm.provider_credentials`, `llm.model_deployments`, and `llm.function_model_config`;
- `llm.moderation_corpus_cases` and `llm.moderation_golden_versions`;
- calibration assignments, institutional demo rows, and any other table covered by
  a production `ApplicationRunner`.

The expected result is zero demo/provider rows unless they were explicitly created
as part of this rehearsal's provider bootstrap. Schema rows created by Flyway are
not demo data. If a runner inserts corpus, golden, fake-provider, or calibration
rows in `prod`, stop the rehearsal and fix its profile/condition before accepting
the deployment.

Finally, collect the Compose config output, startup failure/success logs, Flyway
version, and read-only row counts in the deployment record. Tear down only the
isolated project and its disposable volume after the evidence is captured; never
remove a shared or production volume.

## References

- `compose.server.yaml`
- `compose.mesh.yaml`
- `app/src/main/resources/application.yml`
- `docs/00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md`
- `docs/02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md`
- `docs/contracts/llm-service.openapi.yaml`

## 6. Calibration and evaluation deployment checklist (2026-11-20)

This section describes configuration in this branch, not proof of the values in a running environment. Confirm the effective container configuration and the exact image before deployment.

- The intended three-member team uses the OpenCode Go credential: A `deepseek-v4.1-flash`, B `gpt-6-luna`, arbiter `qwen3.8-flash`. Provision the credential in Vault and the corresponding deployments and assignments; do not put the secret in this document or Compose. A is an operational assignment, not a hard-coded default. `CalibrationTeamResolver.usable` resolves each deployment and its active credential. The code defaults for B and arbiter are in `application.yml` under `llm.evaluation-team`; verify the actual assignments and provider access before use.
- `LLM_CALIBRATION_VERDICT_MODE` defaults to `points`; point thresholds default to mean 5, final case 10 and dimension 20 (`LLM_CALIBRATION_VERDICT_MAX_MEAN_ERROR`, `LLM_CALIBRATION_VERDICT_MAX_CASE_FINAL_ERROR`, `LLM_CALIBRATION_VERDICT_MAX_DIMENSION_ERROR`). Calibration defaults include 5 repetitions, 90 s call timeout and 8192 output tokens. Verify effective values against `application.yml` and overrides.
- In `compose.server.yaml`, `LLM_KAFKA_ENABLED` is required; `LLM_EVALUATIONS_CALIBRATION_GATE_ENABLED`, `LLM_EVALUATION_SCORE_CORRECTED_EVENT_ENABLED` and `LLM_CALIBRATIONS_PROMOTE_EVALUATOR_ENABLED` default to `false`. Confirm intended values and interoperability with the consuming services. Compose only passes explicitly listed variables: putting an unlisted variable in `.env` alone does not pass it to the container.
- Before rollout confirm the quality gate and smoke evidence for the exact integrated image, the compatible release order of practice and notifications before llm, migration preconditions and backup/recovery procedures, Vault access, credential and assignments, event delivery, and success and failure paths. Production values, current data and real-team certification are **not verified** by this document. The dated evidence and plans under `~/Compartido-Mac/analisis-calibracion/` must be checked for the current status.
