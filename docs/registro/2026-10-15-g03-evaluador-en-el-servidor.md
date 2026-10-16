# G03 Evaluador: preparar `compose.server.yaml` y la imagen para el servidor — 2026-10-15

Registro de la rama `feature/evaluador-en-servidor` (base `origin/develop` @ `d9bf0ebb`, ya con #187).
No cambia código Java, contratos ni migraciones: deja el despliegue listo para encender el evaluador.

## 1. Qué cambió

| Archivo | Cambio | Motivo |
|---|---|---|
| `compose.server.yaml` | Pasa al contenedor `LLM_EVALUATIONS_CALIBRATION_GATE_ENABLED`, `LLM_EVALUATION_MODULAR_RUBRICS_ENABLED`, `LLM_EVALUATION_RUBRIC_FROM_CALIBRATION_ENABLED`, `LLM_EVALUATION_SCORE_CORRECTED_EVENT_ENABLED`, `LLM_EVALUATION_SKILLS_ENABLED` (todas `false`) y `LLM_EVALUATION_TIMEOUT_MS` (`8000`) | El compose solo entrega al contenedor las variables que lista: sin esto el `.env` del servidor no podía fijar ni apagar esas banderas |
| `compose.server.yaml` | Tag por defecto de la imagen `v1` → `v12` | `v11` ya está publicada (2026-10-15); `develop` trae la rúbrica desde calibración (#191). `v12` hay que publicarla (`docker push`) antes de usar este compose sin `LLM_IMAGE_TAG`: si no existe en Docker Hub, el `pull` falla |

**Alcance:** solo se exponen banderas y el plazo de la llamada al modelo. El resto de las palancas del evaluador
(`LLM_EVALUATION_RUBRIC_VERSION_ID`, `LLM_EVALUATION_RETRY_AFTER_MINUTES`, `LLM_EVALUATION_DEFERRED_RETRY_*`,
`LLM_EVALUATION_APPEAL_WINDOW_DAYS`, `LLM_EVALUATION_PENDING_*`) **no** se pasan al contenedor a propósito: rigen con el
default de `application.yml`. Si hace falta fijar alguna desde el `.env`, se agrega al compose en un cambio aparte.
`.env.example` y la tabla de variables de ADR-003 tampoco se actualizaron en este PR.

## 2. Estado de las banderas del evaluador (todas apagadas por defecto)

La primera nota **no** necesita calibración: con la compuerta y `rubric-from-calibration` apagadas, el evaluador usa
`llm.evaluation.rubric-version-id`. No encender la compuerta hasta cerrar #7804 ni las rúbricas desde calibración o
modulares hasta la conformidad de Tema 05 (solo acepta `DEFAULT_INSTITUTIONAL` con 5 claves).

## 3. Qué cambió respecto de la guía de puesta en servidor

La guía de partida, `EVALUADOR-CON-IA-EN-EL-SERVIDOR.md`, es un **documento de trabajo externo a este repositorio**
(vive en la carpeta local del equipo, no está versionado acá) y es anterior a ADR-027 y a #191. Lo que sigue se
verificó contra `develop` y se apoya en fuentes del repo, no en ese archivo:

- [ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md) y el registro
  [api-keys-vault-y-modelos-por-curso](2026-10-14-api-keys-vault-y-modelos-por-curso.md).
- [`llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml) (`/admin/provider-credentials/**`,
  `/model-assignments/{function}`).
- [g03-evaluador-rubrica-desde-calibracion](2026-10-15-g03-evaluador-rubrica-desde-calibracion.md) (#191).
- `compose.server.yaml` y `app/src/main/resources/application.yml` (defaults de las banderas).

- **Las API keys van al Vault** (`secret/tpi/g03/llm-providers/...`), no cifradas en la base. El `.vault/` con `role_id`,
  `secret_id` y `ca.pem` del AppRole `g03` tiene que estar junto al compose; sin `VAULT_ADDR` el servicio no arranca.
  `LLM_CREDENTIALS_MASTER_KEY` sigue siendo obligatoria (migración de credenciales viejas y siembra del bot).
- **Rutas de administración:** `/admin/provider-credentials/**` y `/model-assignments/{function}` (por el Gateway,
  `/api/llm/...`, con sesión de ADMIN); ya no se documenta el token de `backoffice-service` como vía principal.
  Confirmar el cuerpo exacto en `docs/contracts/llm-service.openapi.yaml` antes de ejecutar.
- Ya existe `rubric-from-calibration` (apagado): sin calibración `PASSED` se difiere con `RUBRIC_UNAVAILABLE`.

## 4. Pasos que hace una persona en el servidor (no se ejecutaron acá)

1. Publicar la imagen: `docker push iwachito/llm-service:v12`.
2. `.env` del servidor: `LLM_IMAGE_TAG=v12`, `LLM_KAFKA_ENABLED=true` (solo con `llm.events` y `llm.events.DLT`
   confirmados en el broker), `LLM_CREDENTIALS_MASTER_KEY` fija, `LLM_COURSES_SERVICE_TOKEN` real. Para el bot:
   `SPRING_PROFILES_ACTIVE=dev` y `LLM_PROVIDER_FAKE_ENABLED=true`.
3. `docker compose -f compose.server.yaml pull && docker compose -f compose.server.yaml up -d`.
4. Con el modelo real: cargar la credencial y asignar `EVALUATOR` (ver §3); sin modelo asignado, cada intento sale
   `SCORE_DEFERRED` con `EVALUATOR_UNAVAILABLE`.

## 5. Evidencia

Sobre el HEAD mergeado con `origin/develop`: `git diff --check` OK; `docker compose -f compose.server.yaml config`
resuelve y muestra `v12` y las banderas en `false`; `docker build -t iwachito/llm-service:v12 .` OK;
`./mvnw clean verify` excluyendo `RagAlertsPromtoolTest` (falla en Windows por la ruta con backslashes de
`scripts/validate-rag-alerts.sh`; no se relaciona con este cambio) en `BUILD SUCCESS`, Checkstyle sin violaciones y
JaCoCo con las coberturas cumplidas.
Nada de esto prueba el servidor: broker, Vault, Tema 05 y credenciales no se pudieron verificar desde acá.

## Responsable

421374-Quevedo Jaime, Lucas (G03).
