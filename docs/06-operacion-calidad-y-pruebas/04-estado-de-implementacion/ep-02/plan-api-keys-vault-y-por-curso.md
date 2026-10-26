# Plan — API keys en el Vault y configuración por curso

> **Estado: plan, nada implementado (2026-10-14).**
> Decisión: [ADR-027](../../../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md).
> Diseño: [14 — API keys en el Vault y modelos por curso](../../../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md).
> Front: `docs/llm-api-keys/README.md` en `2026-PIV-TPI-FE`.

## Cómo usar este plan

- Cada fase es una rama y un PR desde `develop`, siguiendo la regla de una rama por HU. Las fases
  van en orden, salvo las que dicen que son independientes.
- Cada paso tiene: **qué** se hace, **dónde**, **aprobación** (si toca base, dependencias u
  OpenAPI) y **cómo se verifica**.
- **Definición de hecho, en todos los PRs:**
  - `./mvnw verify` en verde, con Checkstyle, PMD y cobertura ≥ 90 %;
  - casos 2xx, 4xx y 5xx probados;
  - errores en formato RFC 7807;
  - ningún secreto en logs;
  - sin `git push` por parte de agentes.
- Si un paso necesita algo que no está en el diseño, se frena y se consulta (AGENTS.md §3).

## Orden y dependencias

```mermaid
flowchart LR
  F0[F0 Aprobaciones] --> F2[F2 Puerto de secretos]
  F1[F1 Autorización por usuario] --> F4
  F2 --> F3[F3 Adapter Vault] --> F4[F4 ABM completo global]
  F4 --> F5[F5 Credenciales por curso] --> F6[F6 Modelos por curso]
  F6 --> F7[F7 Costos]
  F3 --> F8[F8 Despliegue en servidor]
  F4 --> F8
```

F1 no depende de F2 ni de F3. Conviene hacerla primero, porque destraba al front.

---

## F0 — Aprobaciones (sin código)

| # | Qué | Quién | Resultado |
|---|---|---|---|
| 0.1 | Revisar y aceptar ADR-027 | Equipo G03 | El estado del ADR pasa a "Aceptado" |
| 0.2 | Aprobar la migración de credenciales (Diseño §6.1) | Dueño del repo | OK explícito antes de escribir el SQL |
| 0.3 | Aprobar la migración de overrides por curso (Diseño §6.2) | Dueño del repo | Ídem |
| 0.4 | Aprobar `spring-vault-core` y `org.testcontainers:vault` (test) | Dueño del repo | Ídem |
| 0.5 | Aprobar los cambios de OpenAPI (Diseño §8) | Dueño del repo y quien consuma la API (front) | Ídem |
| 0.6 | Conseguir el AppRole `g03`. G03 se dio de alta el 2026-09-24: averiguar quién del equipo recibió la entrega. Si nadie la tiene, pedirla a Identity (Tema 01). | G03 (→ Identity) | `role_id`, `secret_id` y `ca.pem` |
| 0.7 | ~~Resolver las decisiones abiertas~~: presupuesto y modelos elegibles decididos el 2026-10-14 (Diseño §14) | Equipo | ✅ |

---

## F1 — Autorización por usuario (front → Gateway → llm-service)

> ✅ **Hecho** en `feature/ep02-api-keys-vault-por-curso` (commit `ee44499ea`). Implementado en
> `GatewayUserSupport`, `GoldenSetAuthorization.requireModelAdmin()` y
> `CourseAuthorization.requireCourseManager(...)`. **Resuelto:** el chequeo delegado
> (`requireCourseTeacher` → `Membership.isActiveCourseTeacher()`) acepta los roles reales de Cursos
> (`PROFESSOR`, `GESTOR`, `PROFESSOR_READ_ONLY`, además de `TEACHER`/`DOCENTE`), así que un docente
> con rol real ya no queda afuera al cargar keys del curso (F5).

**Objetivo:** que un usuario ADMIN que llega por el Gateway pueda usar los endpoints de
credenciales, deployments y asignaciones sin pasar por `backoffice-service`.

1. **`LlmAdminAuthorization`** en `adapter/in/web/security/`:
   - `requireAdmin()` acepta un usuario con rol `ADMIN` (`detailsOf(auth).userRoles()`) **o** la
     delegación actual de `backoffice-service` con scope;
   - `requireCourseManager(courseId)` acepta un usuario `ADMIN` o un docente activo del curso
     (`CourseAuthorization.requireTeacher`).
2. Usarla en `ProviderCredentialController`, `ModelAssignmentController` y
   `ModelDeploymentController`. No cambiar golden set, calibración ni consumo.
3. Tests de seguridad:
   - usuario ADMIN → 2xx;
   - usuario sin ADMIN → 403;
   - sin identidad → 401;
   - `backoffice-service` delegado → 2xx (compatibilidad);
   - docente de otro curso → 403.
4. Documentar la regla en `06-gateway-y-discovery` y en el contrato del front
   (`contracts/equipos/frontend-angular.md`).

**Verificación:** prueba por el Gateway con un JWT de ADMIN contra
`GET /api/llm/admin/provider-credentials`. Hoy devuelve 401 y tiene que pasar a 200.

---

## F2 — Puerto de secretos, sin cambio de comportamiento

> ✅ **Hecho** en `feature/ep02-api-keys-vault-por-curso`.

1. `ProviderSecretStorePort` (`store`, `resolve`) en `application/port/out/`, con
   `SecretHandle` sellado. Por ahora solo existe `LocalSecret`; F3 suma `VaultSecret`.
2. `LocalEncryptedSecretStore` en `adapter/out/ai/`, junto a `EncryptedSecretService`. Envuelve el
   cifrado sin cambiar el formato: las credenciales cifradas antes siguen leyéndose igual.
3. `ProviderInvocationGateway.material()` lee los secretos solo a través del puerto. El constructor
   anterior se mantiene como atajo al almacén local, para no tocar los tests existentes.
4. **Pasan a F3**, porque recién ahí tienen sentido:
   - la caché (`CachedSecretResolver`), ya que descifrar localmente no necesita caché;
   - el alta a través del puerto, que se mueve junto con la extracción del servicio de credenciales.

**Verificación:** la suite actual pasa sin tocar sus aserciones, más `LocalEncryptedSecretStoreTest`
(ida y vuelta, formato anterior, errores y el gateway leyendo por el puerto).

---

## F3 — Adapter del Vault

> ✅ **Hecho** en `feature/ep02-api-keys-vault-por-curso`. Las aprobaciones 0.2 (migración), 0.4
> (dependencia) y 0.5 (OpenAPI) se dieron el 2026-10-14, junto con la decisión de que **todas las API
> keys van al Vault**.

1. **Migración `V138__provider_credentials_vault_and_scope.sql`:** alcance, origen del secreto,
   referencia y versión, "rotada el", "editada por" y CHECK de coherencia, más
   `credential_id`/`credential_scope` en `ai_call_log`. Nombre y URL repetidos quedan en la API (ver
   Diseño §6.1).
2. **Dependencias:** `spring-vault-core` (versión del BOM de Spring Cloud, 3.2.0) y
   `org.testcontainers:vault` (test).
3. **`VaultSecretStore`** (`adapter/out/vault/`), con estas características:
   - KV v2, AppRole leído de archivos y CA de la plataforma;
   - timeouts de 2 s para conectar y 3 s para leer;
   - `SecretCache` por ruta + versión, de 5 minutos como máximo;
   - borrado de todas las versiones por metadata;
   - `reachable()` para la línea de estado.
4. **`RoutingSecretStore`:** escribe siempre en el Vault; local solo en `test`/`workbench`. Sin
   `VAULT_ADDR`, el servicio no arranca.
5. **`ProviderCredentialService`:**
   - en el alta, valida con el adapter, reserva el id, escribe la key en el Vault y después la fila;
   - si la fila falla, borra la key escrita (compensación);
   - la máscara real es `gsk_••••a91F`.
6. **`LegacyCredentialSecretsMigration`:** al arrancar pasa al Vault toda credencial `LOCAL`.
7. **Vault de desarrollo** en `compose.yaml` (`vault` + `vault-init`, `labs/infra/vault/`), con la misma
   política `team-g03` de la plataforma. `compose.server.yaml` y `compose.mesh.yaml` apuntan al Vault
   de la plataforma y montan `.vault/`, que está en `.gitignore`.
8. **503** `secret_store_unavailable` con el Vault caído. ADR-003 §4 y `.env.example` actualizados.

**Verificación:**
- `VaultSecretStoreIT` corre contra un Vault 2.1.1 real con el AppRole g03: escribe, lee, versiona
  y borra, y **no puede** escribir fuera de `tpi/g03/*`.
- `ProviderCredentialVaultSchemaIT` corre contra Postgres real: la V138, sus restricciones y la
  migración del legado una sola vez.

---

## F4 — ABM completo global

> ✅ **Hecho** en `feature/ep02-api-keys-vault-por-curso`, a medida de la maqueta del front. El
> detalle de cada endpoint y botón está en el Diseño §8.1.

1. `ProviderCredentialAdminController` (nuevo, no depende de persistencia) y
   `ProviderCredentialAdminService`. El código sirve para cualquier protocolo: los campos, la
   máscara y la prueba de conexión salen de cada adapter (OpenAI compatible, Anthropic, Gemini,
   ONNX local, fake).
2. Endpoints nuevos: editar, "Probar y rotar", probar conexión (antes de guardar y de uno guardado),
   modelos por proveedor (hasta 3), quitar un modelo y el estado del Vault. El listado ahora trae
   `models`, `usage` y `rotated_at`, y la baja responde 409 si el proveedor está en uso.
3. Nombre y URL repetidos: 409 `credential_duplicated` con `field`. La regla la aplica la API y no la
   base (ver Diseño §6.1).
4. Respaldos del Tutor: se comparan por credencial (`ModelAssignmentService`). El test anterior,
   que exigía protocolos distintos, se reescribió con la regla nueva y suma el caso de dos
   credenciales del mismo protocolo.
5. OpenAPI actualizado (`ProviderCredentialCard`, `ProviderConnectionTest`, `ProviderProblem`, …).

**Verificación:**
- `ProviderCredentialAdminIT` corre contra Postgres real, por HTTP como usuario ADMIN del Gateway.
  Cubre la pantalla completa: alta, probar, 3 modelos y 409 al cuarto, asignar al Moderador,
  "Usado por", 409 al quitar en uso, rotar, editar, nombre y URL repetidos, quitar uno libre,
  estado y 403 para el docente.
- Hay tests unitarios del servicio y del controlador, con ejemplos de Anthropic y Gemini.

---

## F5 — Credenciales por curso

> ✅ **Hecho** en `feature/ep02-api-keys-vault-por-curso`. No necesitó migración: el alcance por
> curso ya estaba en la V138.

1. `CourseProviderCredentialController` (`/courses/{courseId}/provider-credentials/**`,
   `/courses/{courseId}/model-deployments/{id}`). Reutiliza `ProviderCredentialService` y
   `ProviderCredentialAdminService` con un **alcance** (`null` = global, o el curso). Un alcance
   nunca ve ni toca las keys de otro: responde 404.
2. Las keys del curso van al Vault en `tpi/g03/llm-providers/courses/{curso}/{id}`.
3. `GET /courses/{courseId}/model-deployments` devuelve **todos** los modelos globales habilitados y
   los de las keys del curso. El listado y la asignación globales excluyen las keys de curso: un
   modelo de un curso no se puede asignar globalmente (400).
4. "Usado por" y la regla de "en uso" cuentan también las asignaciones de los cursos, así que no se
   puede quitar un proveedor que un curso usa.

---

## F6 — Modelos por función, por curso

> ✅ **Hecho** en `feature/ep02-api-keys-vault-por-curso`. La migración `V139` (§6.2) se aprobó el
> 2026-10-14.

1. `V139__course_function_model_overrides.sql`: `course_function_model_config` y
   `course_function_model_backups`.
2. **Resolución al invocar, sin cambiar firmas:** el curso sale del `AiCallScope` que ya abren el
   tutor, el evaluador, el RAG y el agente.
   - `FunctionModelConfigRepository.find(función, curso)` y
     `FunctionModelCandidateRepository.loadRuntime(función, curso)` usan la fila del curso si existe
     y está `ACTIVE`; si no, la global.
   - No se salta de la cadena del curso a la global.
3. `CourseModelAssignmentService` y `CourseModelAssignmentController`
   (`/courses/{courseId}/model-assignments/**` y `/admin/course-model-overrides`).
   - **Funciones personalizables:** Tutor (principal + hasta 2 respaldos de proveedores configurados
     distintos), Moderador, Evaluador y Embeddings. El Generador sigue global.
   - **Modelos admitidos:** solo globales habilitados o de keys del mismo curso.
   - **Tipo de modelo:** Embeddings solo acepta modelos `embedding` y el resto solo `chat`.
   - **Evaluador:** queda `PENDING_CALIBRATION` y mientras tanto rige el anterior.
4. **Embeddings por curso:**
   - `ACTIVE_EMBEDDING_MODEL` pasa a ser el modelo efectivo del curso de cada documento (curso o
     global). Lo usan la búsqueda vectorial y el reindexado.
   - El worker de reindexado agrupa los fragmentos por curso y vectoriza cada grupo con el modelo de
     ese curso.
   - Las búsquedas del chat RAG y del agente vectorizan la pregunta con el modelo del curso.
5. **Activación del evaluador del curso (hecho, `feature/ep02-calibracion-evaluador-por-curso`):**
   las corridas del curso calibran el evaluador que eligió el curso, y al activarse esa
   calibración la fila pasa de `PENDING_CALIBRATION` a `ACTIVE` si el modelo también aprobó la
   calibración base (ADR-018, D-4). Detalle en el diseño, §9.3.
6. **Nota de costo:** al subir material, la ingesta todavía vectoriza con el modelo global. Si el
   curso tiene su propio modelo de embeddings, el reindexado corrige esos fragmentos solo, lo que
   cuesta una vectorización de más.

**Verificación:** `CourseProviderModelsIT` corre contra Postgres real.
- Keys del curso aisladas de lo global y de otro curso.
- El curso ve los modelos globales y los propios.
- 400 al asignar globalmente un modelo de curso.
- Moderador y Tutor del curso (con respaldo global) rigen solo para ese curso.
- El Evaluador queda pendiente y sigue el global.
- 409 al quitar una key que usa un curso.
- Indicador para el ADMIN y vuelta a la global.

---

## F7 — Costos y consumo

1. `ai_call_log` suma `credential_id` y `credential_scope`. Si se aprobó, va en la migración de F3;
   si no, en una aparte, con su aprobación.
2. `ai_provider_funds` descuenta solo las llamadas con credenciales `GLOBAL`.
3. **Todo el consumo del curso cuenta contra `course_ai_budget`**, también el hecho con la key
   propia del curso. Verificar que el control de presupuesto y `student_ai_allocation` actúen
   igual con las dos keys. Test: un curso con la key propia y el presupuesto agotado recibe el
   mismo bloqueo que con la key de la plataforma.
4. En el reporte de consumo, mostrar el origen de la key: "Plataforma" o "Key propia del curso".

---

## F8 — Despliegue en el servidor (`186.182.86.167`, `~/llm-service`)

> El `compose.server.yaml` del servidor está **atrasado** respecto del de `develop`: le faltan,
> entre otras cosas, `LLM_EVALUATION_*_TRUSTED_SERVICE` y `LLM_GENERATOR_JOBS_DAILY_QUOTA`, y
> tiene finales de línea CRLF. Hay que partir del archivo del repo, no del que está en el servidor.

1. **Credenciales del Vault** (paso 0.6):
   ```bash
   mkdir -p ~/llm-service/.vault && chmod 700 ~/llm-service/.vault
   # role_id y ca.pem los entrega Identity; el secret_id llega envuelto (10 min, un solo uso):
   VAULT_ADDR=https://tpi-vault.tail767776.ts.net:8200 VAULT_CACERT=~/llm-service/.vault/ca.pem \
     vault unwrap -field=secret_id <wrapping_token> > ~/llm-service/.vault/secret_id
   chmod 400 ~/llm-service/.vault/*
   ```
   El usuario del contenedor tiene que poder leerlos. Ajustar el dueño si la imagen no corre como root.
2. **Prueba de conectividad**, antes de cambiar la imagen:
   ```bash
   docker exec llm-service wget -qO- https://tpi-vault.tail767776.ts.net:8200/v1/sys/health
   ```
   El 2026-10-14 respondió `initialized: true` y `sealed: false`.
3. **`compose.server.yaml`** (desde el repo), en el servicio `llm-service`:
   ```yaml
   environment:
     LLM_CREDENTIALS_STORE: "${LLM_CREDENTIALS_STORE:-local}"
     VAULT_ADDR: "${VAULT_ADDR:-https://tpi-vault.tail767776.ts.net:8200}"
     VAULT_CACERT: /vault/tls/ca.pem
     LLM_VAULT_ROLE_ID_FILE: /vault/auth/role_id
     LLM_VAULT_SECRET_ID_FILE: /vault/auth/secret_id
   volumes:
     - ./.vault/role_id:/vault/auth/role_id:ro
     - ./.vault/secret_id:/vault/auth/secret_id:ro
     - ./.vault/ca.pem:/vault/tls/ca.pem:ro
   ```
4. **Imagen nueva** con F3 y F4. Ya no existe un modo local para probar antes: la imagen arranca
   solo con el Vault configurado. Por eso los pasos 1 a 3 van antes del despliegue.
5. **Las credenciales que ya existen se migran solas** al primer arranque con el Vault. Verificar con
   `select secret_source, count(*) from llm.provider_credentials group by 1;`: tiene que quedar todo
   en `VAULT`.
6. **Retirar `LLM_CREDENTIALS_MASTER_KEY`** solo cuando el conteo de `LOCAL` activas sea 0, y
   **guardar una copia** de la clave por si hay que restaurar un backup viejo de la base.
7. **Obligatorio (todas las API keys al Vault):** mover las keys de moderación
   (`LLM_MODERATION_*_API_KEY` y `GROQ_API_KEY`) a `secret/tpi/g03/env` con el Vault Agent estándar
   (`docs/vault-teams.md` de la plataforma) y sacarlas del `.env`. Lo mismo, opcionalmente, para la
   contraseña de la base.

**Rollback:** volver a la imagen anterior **no sirve** una vez migradas las keys, porque la imagen
vieja no lee del Vault. Antes del despliegue, guardar un backup de `llm.provider_credentials`. Si
hay que volver atrás, restaurar ese backup junto con la imagen anterior.

---

## Checklist de documentación por PR

- [ ] OpenAPI actualizado (`contracts/llm-service.openapi.yaml`)
- [ ] ADR-003 §4 y `.env.example`, si hay variables nuevas
- [ ] `model-deployments.md` y `runbook-ai-gateway.md` de esta carpeta, si cambia la resolución
- [ ] La fase de este plan anotada como hecha, con el número de PR
- [ ] Aviso al front si cambia un contrato que consume
