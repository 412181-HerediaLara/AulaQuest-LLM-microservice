# API keys de proveedores en el Vault y modelos por curso (ADR-027)

Fecha: 2026-10-14. Épica EP-02 — AI Gateway, modelos y resiliencia. Rama
`feature/ep02-api-keys-vault-por-curso` (fases F1 a F6 del plan).

## Decisión anterior

- Las API keys de proveedores se guardaban cifradas en la base de llm-service (AES-256-GCM con
  `LLM_CREDENTIALS_MASTER_KEY`). No se podían editar ni rotar: solo crear y borrar.
- Qué modelo usa cada función era una sola configuración global.
- El front administraba proveedores y modelos por `backoffice-service`
  (`/api/backoffice/llm/**`), que no está desplegado.

## Motivo

- La plataforma ofrece el Vault de Identity (Tema 01) con el AppRole `g03` y la política
  `team-g03`; guardar keys en la base duplicaba esa responsabilidad.
- Cada curso necesita poder usar sus propias keys y elegir el modelo de cada función.
- El front necesita llegar a llm-service por el Gateway con la sesión del usuario.

## Regla vigente

- **Todas las API keys van al Vault** (`secret/tpi/g03/llm-providers/{global|courses/<curso>}/<id>`).
  La base guarda solo la referencia, la versión y la máscara. Sin `VAULT_ADDR` el servicio no
  arranca; el modo local queda solo para los perfiles `test` y `workbench`. Las credenciales viejas
  se migran solas al arrancar.
- **Alcance global o de curso.** Lo global lo administra ADMIN; lo del curso, el docente activo del
  curso o ADMIN. El consumo con una key del curso cuenta contra el presupuesto del curso. El docente
  puede elegir cualquier modelo global habilitado y los de sus keys.
- **Modelos por función, con override por curso.** El evaluador del curso queda
  `PENDING_CALIBRATION` hasta calibrarse; mientras tanto rige el anterior.
- **El front llama por el Gateway** (`/api/llm/admin/**`, `/api/llm/model-assignments/**`,
  `/api/llm/courses/{courseId}/**`). Se mantiene la regla anterior para `backoffice-service`.

## Fuentes

- [`ADR-027`](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md).
- Handover del Vault de la plataforma (Identity, Tema 01).
- Maqueta aprobada del ABM de API keys (equipo del front).

## Documentos V2 corregidos

- [`14-api-keys-vault-y-modelos-por-curso.md`](../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md) (diseño).
- [`plan-api-keys-vault-y-por-curso.md`](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/plan-api-keys-vault-y-por-curso.md) (plan F1–F8).
- [`04-seguridad-y-pipeline-de-filtros.md`](../02-arquitectura-y-plataforma/06-gateway-y-discovery/04-seguridad-y-pipeline-de-filtros.md) §5.
- [`frontend-angular.md`](../contracts/equipos/frontend-angular.md) y
  [`llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml) (cambios aditivos).
- ADR-003 (variables de entorno) y `.env.example`.

## Documentos históricos relacionados

- [`tema-12-adenda-secretos-por-referencia-borrador.md`](../contracts/equipos/tema-12-adenda-secretos-por-referencia-borrador.md),
  que queda reemplazado por ADR-027.

## Responsable

412449-PICCO (G03).

## Evidencia de prueba

- `git diff --check` y `./mvnw clean verify` en verde, incluidos Checkstyle y PMD. `jacoco:report`:
  96,4 % de líneas.
- ITs: `VaultSecretStoreIT` (Vault en Testcontainers con la política `team-g03` real),
  `ProviderCredentialVaultSchemaIT`, `ProviderCredentialAdminIT` y `CourseProviderModelsIT`.
- Prueba de punta a punta en local (`compose.yaml` + `compose.debug.yaml`) con los headers del
  Gateway:
  - la key queda en el Vault y la base no guarda nada cifrado; la credencial sembrada se migró sola;
  - una key inválida contra Anthropic real da 422; la rotación rechazada da 422 y conserva la versión;
  - nombre repetido da 409; el cuarto modelo de un proveedor da 409 `model_limit`;
  - quitar algo en uso da 409 con `usages`;
  - curso: la key queda en la ruta del curso y no se ve en lo global; personalizar y volver a lo
    global funcionan; el evaluador queda `PENDING_CALIBRATION`;
  - un docente en una ruta global da 403 y sin identidad da 401;
  - con el Vault caído, el estado da `reachable: false` y el alta da 503 sin guardar nada;
  - después de reiniciar llm-service, la key sigue y se lee del Vault.
- No se pudo probar en local el permiso del docente en las rutas de curso: necesita courses-service
  (responde 503). Está cubierto con tests unitarios.
- `scripts/test-compose-restart.sh` no corre en `develop`: usa `compose.workbench.yaml`, que se borró
  en `feac38988`. Es un problema previo a este cambio; el reinicio se verificó a mano como se indica
  arriba.
