# G03 Evaluador: preparar `compose.server.yaml` y la imagen para el servidor — 2026-10-15

Registro de la rama `feature/evaluador-en-servidor` (desde `origin/develop` @ `05e00aee`, 0 commits atrás).
No cambia código Java, contratos ni migraciones: deja el despliegue listo para encender el evaluador.

## 1. Qué cambió

| Archivo | Cambio | Motivo |
|---|---|---|
| `compose.server.yaml` | Pasa al contenedor `LLM_EVALUATIONS_CALIBRATION_GATE_ENABLED`, `LLM_EVALUATION_MODULAR_RUBRICS_ENABLED`, `LLM_EVALUATION_RUBRIC_FROM_CALIBRATION_ENABLED`, `LLM_EVALUATION_SCORE_CORRECTED_EVENT_ENABLED`, `LLM_EVALUATION_SKILLS_ENABLED` (todas `false`) y `LLM_EVALUATION_TIMEOUT_MS` (`8000`) | El compose solo entrega al contenedor las variables que lista: sin esto el `.env` del servidor no podía fijar ni apagar esas banderas |
| `compose.server.yaml` | Tag por defecto de la imagen `v1` → `v12` | `v11` ya está publicada (2026-10-15); `develop` trae la rúbrica desde calibración (#191) |

## 2. Estado de las banderas del evaluador (todas apagadas por defecto)

La primera nota **no** necesita calibración: con la compuerta y `rubric-from-calibration` apagadas, el evaluador usa
`llm.evaluation.rubric-version-id`. No encender la compuerta hasta cerrar #7804 ni las rúbricas desde calibración o
modulares hasta la conformidad de Tema 05 (solo acepta `DEFAULT_INSTITUTIONAL` con 5 claves).

## 3. Lo que quedó desactualizado en `EVALUADOR-CON-IA-EN-EL-SERVIDOR.md`

Verificado contra `develop`; el documento es anterior a ADR-027 y a #191:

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

Ver el resumen de entrega de la sesión: `git diff --check`, `docker compose config`, build de la imagen y `verify`.
Nada de esto prueba el servidor: broker, Vault, Tema 05 y credenciales no se pudieron verificar desde acá.

## Responsable

421374-Quevedo Jaime, Lucas (G03).
