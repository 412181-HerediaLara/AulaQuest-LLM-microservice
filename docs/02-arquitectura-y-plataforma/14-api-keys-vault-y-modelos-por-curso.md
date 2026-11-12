# 14 — API keys en el Vault y modelos por curso

> Para la política económica vigente y la ampliación de usos personales de ADR-029, ver
> [fronteras de Créditos y API keys](fronteras-economicas-creditos-y-api-keys.md).
> Las secciones fechadas siguientes conservan el diseño y sus enmiendas históricas.

> Lectura vigente del cierre Sprint 3: las secciones originales conservan el corte del diseño
> del 14/10. #182/#205 ya integraron Vault, multikey, USER y configuración por curso; no se
> reimplementan aquí. El estado comprobable y la separación costo/fondos/presupuesto/cargo
> están en [arquitectura 15](15-ai-gateway-y-economia-durable.md). #206 se integró en 72c9ea364.
> La conexión económica preserva esas identidades; no introduce nuevas reglas de selección,
> fondos ni Vault, y no constituye aprobación de una política comercial.

> **Vigente desde el 2026-10-21 ([§16](#16-la-key-personal-del-docente-solo-para-su-generador-y-el-tutor-2026-10-21)):** la key
> personal del docente ya no se asigna a las funciones del curso. Lo que §8.2, §14 #2/#4 y §15 dicen de "Mis keys" en las
> asignaciones del curso y en el paso único queda reemplazado por esa sección.

> **Estado: diseño propuesto (2026-10-14).** Decisión: [ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md).
> Pasos: [Plan de implementación](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/plan-api-keys-vault-y-por-curso.md).
> Front: `docs/llm-api-keys/README.md` en `2026-PIV-TPI-FE`.
> Nada de lo marcado como **nuevo** existe todavía. Las migraciones de §6 son propuestas y no
> están escritas.

## 1. Resumen

- El ADMIN carga las API keys **globales**. El docente de un curso, o el ADMIN, puede cargar keys
  **propias del curso**.
- Las keys se guardan en el Vault de la plataforma. En nuestra base queda solo la referencia.
- Cada función (Tutor, Moderador, Evaluador, Embeddings) tiene un modelo global, y cada curso
  puede reemplazarlo.
- Rotar una key no cambia el `id` de la credencial, así que no se rompen los modelos, las
  asignaciones ni la calibración.
- El front llama siempre a través del Gateway: `/api/llm/**`.

## 2. Qué existe hoy

| Tema | Estado en `develop` (`310ff4be2`) |
|---|---|
| Alta y listado de credenciales | `POST`/`GET /api/llm/admin/provider-credentials`. Formulario dinámico a partir de `GET /admin/providers` (`CredentialField`). |
| Baja | `DELETE /admin/provider-credentials/{id}` pasa la credencial a `DISABLED`. |
| Modificación y rotación | **No existen.** |
| Dónde está la key | `provider_credentials.encrypted_secrets` (AES-256-GCM, `LLM_CREDENTIALS_MASTER_KEY`). Se descifra solo en `ProviderInvocationGateway.material()`. |
| Modelos por credencial | `POST …/{id}/deployments`, hasta 3 (`MAX_DEPLOYMENT_SLOT`). |
| Asignación por función | `GET/PUT /api/llm/model-assignments/{function}` y `/{function}/candidates` (principal + 2 respaldos del Tutor). Solo global. |
| Por curso | Solo lectura: `GET /courses/{courseId}/model-deployments` devuelve la lista global. |
| Autorización | Exige que llame `backoffice-service` con scope (`GatewayIdentitySupport.requireTrusted`). El ADMIN desde el front recibe 401. |
| Front | `09-llm-providers` y `10-llm-models` llaman a `/api/backoffice/llm/**`, que el Gateway enruta a `backoffice-service`, y ese servicio no está desplegado. |

## 3. Arquitectura

```mermaid
flowchart LR
  FE[Front Angular<br/>Backoffice / Curso] -->|JWT usuario<br/>/api/llm/**| GW[API Gateway]
  GW -->|X-User-Id, X-User-Roles| LLM[llm-service]
  LLM -->|AppRole g03<br/>KV v2 HTTPS| V[(Vault plataforma<br/>tpi-vault.tail767776.ts.net:8200)]
  LLM --> DB[(Postgres llm<br/>solo referencias)]
  LLM -->|M1 AI Gateway| P[Proveedores LLM]
  LLM -->|membresía docente| GW
```

- El front **nunca** recibe una key en claro. Las respuestas traen solo la máscara.
- El único lugar que lee el secreto sigue siendo M1, cuando arma el `ProviderCredentialMaterial`
  (regla 7 de "Parte 5 — Secretos" en `01-operacion-e-ingenieria.md`).

## 4. Vault

### 4.1 Datos de la plataforma

| Dato | Valor |
|---|---|
| Dirección | `https://tpi-vault.tail767776.ts.net:8200` (usar el FQDN: `tpi-vault` a secas no resuelve desde `mesh-llm`) |
| TLS | CA propia de la plataforma. Se entrega como `ca.pem` en el alta del equipo. |
| Motor | KV v2, montado en `secret/` |
| Auth | AppRole `g03` (`role_id` + `secret_id`). Token de 1 h, renovable hasta 4 h. `secret_id` sin vencimiento. |
| Política | `team-g03`: en `secret/data/tpi/g03/*` permite `create`, `read`, `update`, `patch` y `delete`. En `secret/metadata/tpi/g03/*` permite `read`, `list` y `delete`. |
| Operador | Identity (`tpi-system-compose`, `docs/vault-teams.md`) |

### 4.2 Rutas

| Alcance | Ruta KV (relativa al montaje `secret/`) |
|---|---|
| Global | `tpi/g03/llm-providers/global/{credentialId}` |
| Curso | `tpi/g03/llm-providers/courses/{courseCohortId}/{credentialId}` |

- **Contenido:** el mapa de secretos que pide el adapter, por ejemplo `{"apiKey": "…"}`. La
  configuración pública (como `baseUrl`) sigue en `public_configuration`.
- **En la base:**
  - `secret_ref`: la ruta;
  - `secret_version`: la versión que devolvió el `PUT`;
  - `secret_mask`: la máscara.
- **Rotar:** se escribe en la misma ruta y KV v2 crea la versión siguiente.
- **Dar de baja:** se borra la metadata, lo que elimina todas las versiones. La fila queda `DISABLED`.
- **`max_versions`:** la política no permite escribir metadata, así que rige el default del
  montaje. Si hiciera falta limitarlo, lo configura Identity.

### 4.3 Cliente

- Se usa `spring-vault-core` con `AppRoleAuthentication` y la gestión de sesión de la librería,
  que renueva el token y vuelve a hacer login al llegar al máximo de 4 h.
- `role_id` y `secret_id` se leen de **archivos**, no de variables. Es el mismo formato que entrega
  Identity: `.vault/role_id` y `.vault/secret_id`.
- La CA se carga desde `VAULT_CACERT`. No se desactiva la verificación TLS.
- Timeouts cortos: conexión de 2 s y lectura de 3 s.

### 4.4 Caché

- `CachedSecretResolver` envuelve al puerto.
- La clave de la caché es `(credentialId, secretVersion)` y el TTL es `LLM_CREDENTIALS_CACHE_TTL`
  (5 minutos por defecto, nunca más).
- Al rotar o dar de baja se invalida en la instancia que atendió el pedido. Las demás instancias
  se ponen al día al vencer el TTL o cuando ven una `secret_version` nueva en la base.
- El valor vive en memoria y nunca se escribe en logs ni en disco.

## 5. Componentes en llm-service

```
application/port/out/ProviderSecretStorePort      store(scope, id, Map) → SecretHandle
                                                  resolve(SecretHandle) → Map
                                                  destroy(SecretHandle)
adapter/out/secrets/LocalEncryptedSecretStore     envuelve EncryptedSecretService (lo de hoy)
adapter/out/secrets/VaultSecretStore              spring-vault-core, KV v2, AppRole
adapter/out/secrets/CachedSecretResolver          caché con TTL e invalidate(id)
application/service/ProviderCredentialService     alta, edición, rotación y baja (global y curso)
application/service/CourseModelAssignmentService  overrides por curso
application/service/ModelResolutionService        curso → global, arma la cadena de candidatos
adapter/in/web/LlmAdminAuthorization              ADMIN usuario | backoffice delegado | docente del curso
```

- **Todas las API keys van al Vault** (ADR-027 §8). `RoutingSecretStore` escribe siempre en el
  Vault. `LLM_CREDENTIALS_STORE=local` solo se admite con los perfiles `test` y `workbench`. La
  lectura usa el `secret_source` de cada fila. Las filas `LOCAL` que quedan se migran al arrancar
  (`LegacyCredentialSecretsMigration`, idempotente; si el Vault está caído, reintenta en el próximo
  arranque).
- **Alta en modo vault:**
  1. validar con el adapter;
  2. reservar el `id`;
  3. escribir en el vault;
  4. insertar la fila.

  Si el insert falla, se borra lo escrito en el vault (compensación).
- `ProviderInvocationGateway.material()` pasa a resolver por el puerto, en vez de llamar directo a
  `EncryptedSecretService`.

## 6. Modelo de datos (propuesta, requiere aprobación)

El número de versión final es el próximo libre cuando se abra el PR. Hoy el último es `V98`.

### 6.1 Credenciales: alcance y origen del secreto

```sql
CREATE TYPE llm.provider_secret_source AS ENUM ('LOCAL', 'VAULT');
CREATE TYPE llm.provider_credential_scope AS ENUM ('GLOBAL', 'COURSE');

ALTER TABLE llm.provider_credentials
  ADD COLUMN scope llm.provider_credential_scope NOT NULL DEFAULT 'GLOBAL',
  ADD COLUMN course_cohort_id UUID,
  ADD COLUMN secret_source llm.provider_secret_source NOT NULL DEFAULT 'LOCAL',
  ADD COLUMN secret_ref VARCHAR(255),
  ADD COLUMN secret_version INTEGER,
  ADD COLUMN rotated_at TIMESTAMPTZ,
  ADD COLUMN updated_at TIMESTAMPTZ,
  ADD COLUMN updated_by_user_id UUID,
  ALTER COLUMN encrypted_secrets DROP NOT NULL,
  ALTER COLUMN secret_nonce DROP NOT NULL;

ALTER TABLE llm.provider_credentials
  ADD CONSTRAINT provider_credentials_scope_chk CHECK (
    (scope = 'GLOBAL' AND course_cohort_id IS NULL)
    OR (scope = 'COURSE' AND course_cohort_id IS NOT NULL)),
  ADD CONSTRAINT provider_credentials_secret_source_chk CHECK (
    (secret_source = 'LOCAL' AND encrypted_secrets IS NOT NULL AND secret_nonce IS NOT NULL
       AND secret_ref IS NULL)
    OR (secret_source = 'VAULT' AND secret_ref IS NOT NULL AND secret_version IS NOT NULL
       AND encrypted_secrets IS NULL AND secret_nonce IS NULL));

-- Nombre y URL repetidos: los controla la API (409), no la base (ver abajo).
CREATE INDEX provider_credentials_course_idx
  ON llm.provider_credentials (course_cohort_id) WHERE scope = 'COURSE';
```

- Las filas que ya existen quedan `GLOBAL` y `LOCAL` por los defaults, así que la migración no
  pierde datos.
- **Ni el nombre ni la URL repetidos son índices de la base.** En el servidor ya conviven dos
  credenciales de Groq con la misma URL (relevado el 2026-10-14), las bases de desarrollo y los
  tests repiten nombres, y un índice haría fallar la migración. La regla "Ya hay un proveedor con
  ese nombre" de la maqueta la aplica la API (409), dentro de cada alcance, al crear o editar.
- **No** se pone un índice único sobre `provider_key` solo. Groq, OpenAI y OpenRouter comparten
  `openai-compatible` y tienen que poder convivir. La unicidad es solo por nombre dentro de cada
  alcance.
- **La URL se puede repetir (HU 10111, 2026-10-16).** Antes la API también rechazaba otra
  credencial con el mismo `(protocolo, baseUrl)` ("Ya hay un proveedor con esa URL"). Eso impedía
  tener dos cuentas del mismo proveedor, como "Groq A" y "Groq B", para repartir funciones o usar
  una de respaldo de la otra. La regla de respaldos del tutor ya compara credenciales, no
  proveedores, así que no hizo falta cambiar nada más.
- **El alta prueba la key (HU 10087, 2026-10-16).** Antes una key inventada quedaba `ACTIVE` y
  recién fallaba al usarla; la rotación ya la probaba. Ahora el alta pide el catálogo de modelos
  antes de escribir en el Vault: si el proveedor la rechaza responde 422, y si no responde, 503. En
  los dos casos no se guarda nada.
- **Las URLs de proveedor tienen que ser públicas (HU 10087, SSRF).** Un docente puede cargar una
  key y apretar "Probar conexión", así que una URL a la red interna, a `localhost` o a los
  metadatos de la nube (`169.254.169.254`) haría que el servidor les mande pedidos. El
  `ProviderRegistry` envuelve cada adapter con `ProviderEndpointGuard`, que revisa las URLs de la
  configuración al validar (guardar) y antes de descubrir modelos, invocar o generar embeddings
  (conectar), y responde 422 `INVALID_CONFIGURATION`. Usa la misma clasificación de direcciones
  que el RAG (`OutboundUrlGuard`).
  - `llm.providers.allow-private-endpoints` (`LLM_PROVIDERS_ALLOW_PRIVATE_ENDPOINTS`) lo apaga:
    vale `false` por defecto y `true` solo en el perfil `test` y en `local-demo` (el laboratorio
    de failover usa `127.0.0.1`). Para un servidor de modelos local en desarrollo (Ollama, LM
    Studio) hay que prenderlo a mano. Nunca en el server.
  - Riesgo aceptado: el cliente HTTP vuelve a resolver el host al conectar (DNS rebinding). Lo
    acota la caché de DNS de la JVM y que el control se repite en cada conexión; los adapters no
    siguen redirects.
- Los deployments heredan el alcance de su credencial (`model_deployments.credential_id`), así que
  esa tabla no cambia.

### 6.2 Overrides por curso

```sql
CREATE TABLE llm.course_function_model_config (
  course_cohort_id    UUID        NOT NULL,
  function            VARCHAR(32) NOT NULL
    CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding')),
  model_deployment_id UUID        NOT NULL REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  enabled             BOOLEAN     NOT NULL DEFAULT true,
  activation_state    VARCHAR(24) NOT NULL DEFAULT 'ACTIVE'
    CHECK (activation_state IN ('ACTIVE', 'PENDING_CALIBRATION')),
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_by_user_id  UUID,
  PRIMARY KEY (course_cohort_id, function)
);

CREATE TABLE llm.course_function_model_backups (
  course_cohort_id    UUID        NOT NULL,
  function            VARCHAR(32) NOT NULL,
  priority            SMALLINT    NOT NULL CHECK (priority BETWEEN 1 AND 2),
  model_deployment_id UUID        NOT NULL REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  PRIMARY KEY (course_cohort_id, function, priority),
  UNIQUE (course_cohort_id, function, model_deployment_id),
  FOREIGN KEY (course_cohort_id, function)
    REFERENCES llm.course_function_model_config (course_cohort_id, function) ON DELETE CASCADE
);
```

- Sin fila para un curso y una función, ese curso usa la configuración global. "Volver a la
  global" es borrar la fila.
- `activation_state = PENDING_CALIBRATION` se usa solo para el Evaluador (§9.3).
- Una regla que la base no puede expresar y valida el servicio, con lock: el deployment tiene que ser
  - de una credencial `GLOBAL` habilitada por ADMIN, o
  - de una credencial `COURSE` del **mismo** curso.

## 7. Autorización

El Gateway valida el JWT y reemplaza los headers de identidad (`X-User-Id`, `X-User-Roles`).
llm-service decide con esta tabla:

| Recurso | Quién puede |
|---|---|
| `/api/llm/admin/**` de credenciales, modelos y asignaciones globales | Usuario con rol `ADMIN`, o `backoffice-service` con el scope actual y un ADMIN delegado (compatibilidad) |
| Lectura de la IA del curso: `GET` de `/api/llm/courses/{courseId}/providers`, `/secret-store/status`, `/provider-credentials`, `/model-assignments` y `/model-deployments` | Usuario `ADMIN`, o docente activo del curso con los roles que informa Cursos: `PROFESSOR`, `GESTOR`, `PROFESSOR_READ_ONLY`, `TEACHER` o `DOCENTE` (`CourseAuthorization.requireCourseManager`) |
| Cambios en la IA del curso: crear, editar, rotar y quitar keys, probar conexión, registrar y quitar modelos, asignar y volver a lo global | Usuario `ADMIN`, o docente activo con `can_write = true` en Cursos y rol de escritura (`PROFESSOR`, `GESTOR`, `TEACHER` o `DOCENTE`) (`CourseAuthorization.requireCourseEditor`) |

> **HU 10108 (2026-10-16):** antes los dos casos usaban `requireTeacher`, que solo aceptaba
> `TEACHER` y `DOCENTE`. Cursos informa `PROFESSOR` o `GESTOR`, así que ningún profe real podía
> entrar, y tampoco se miraba el permiso de escritura. Ahora usa las mismas reglas que golden sets
> y rúbricas del curso (`isActiveCourseTeacher` y `canMutate`).

- Se implementa como un `LlmAdminAuthorization` nuevo que reutiliza
  `GatewayIdentitySupport.detailsOf(auth).userRoles()`.
- **Hoy `requireAdminAndScope` exige además que llame `backoffice-service`. Esa condición se
  afloja solo para estos recursos**, no para golden set ni calibración.
- Se sigue respondiendo 401 sin identidad y 403 si falta el rol o la membresía.

## 8. API

Todas las rutas van bajo `/api/llm`. ✅ = ya existe; 🆕 = nueva; ✏️ = cambia de forma compatible.

### 8.1 Global (ADMIN) — ✅ implementado (F4)

La fuente de verdad del contrato es `contracts/llm-service.openapi.yaml`. Esta tabla es el resumen.

| Método y ruta | Botón de la maqueta | Qué hace |
|---|---|---|
| `GET /admin/providers` | Paso 1 de "Agregar proveedor" | Protocolos instalados y sus `CredentialField` |
| `GET /admin/provider-credentials` | Las tarjetas | `ProviderCredentialCard`: `mask`, `created_at`, `rotated_at`, `models` (con `kind`) y `usage` (función, rol y modelo). Solo proveedores globales. |
| `POST /admin/provider-credentials/connection-test` | "Probar conexión" del alta | Prueba la key sin guardar nada. Devuelve `latency_ms` y los modelos con su `kind`. 422 si el proveedor la rechaza. |
| `POST /admin/provider-credentials` | "Agregar proveedor" | La key va al Vault. 409 `credential_duplicated` (`field`: `display_name` o `baseUrl`). 503 con el Vault caído. |
| `POST /admin/provider-credentials/{id}/connection-test` | Menú → "Probar conexión" | Igual que la anterior, con la key del Vault |
| `PATCH /admin/provider-credentials/{id}` | Menú → "Editar" | Nombre y configuración. No toca la key. 409 por nombre repetido. |
| `PUT /admin/provider-credentials/{id}/secret` | Menú → "Probar y rotar" | Prueba la key nueva contra el proveedor. Si la rechaza, 422 y sigue la actual. Si no, escribe una versión nueva en la misma ruta. |
| `DELETE /admin/provider-credentials/{id}` | Menú → "Quitar proveedor" | 409 `credential_in_use` con `usages`. Si nadie lo usa, borra la key del Vault, archiva sus modelos y lo deshabilita. |
| `POST /admin/provider-credentials/{id}/models` | Elegir un modelo en Modelos LLM | Registra el modelo (hasta 3 por proveedor). 409 `model_limit`. `kind` es opcional y, si falta, se infiere del nombre. |
| `DELETE /admin/model-deployments/{id}` | Quitar un modelo que ya no se usa | 409 si una función lo usa |
| `GET /admin/secret-store/status` | Línea "Vault conectado" | `{store, reachable}` |
| `GET/PUT /model-assignments/{function}` · `/{function}/candidates` | Tarjetas de Modelos LLM | Sin cambios de forma. La regla de respaldos del Tutor compara por **proveedor configurado** (credencial). |

- No hace falta `Idempotency-Key` para rotar: repetir la rotación con la misma key solo crea otra versión con el mismo valor.
- Que cada modelo registrado tenga su `kind` evita que la tarjeta de Embeddings ofrezca modelos de chat. Se guarda en `model_deployments.capabilities`, así que no requiere migración.

### 8.2 Curso (docente del curso o ADMIN) — ✅ implementado (F5 y F6)

| Método y ruta | Qué hace |
|---|---|
| `GET /courses/{courseId}/providers` | Paso 1 del alta: los mismos protocolos que `/admin/providers`, porque el docente no puede leer la ruta de ADMIN |
| `GET /courses/{courseId}/secret-store/status` | Línea del Vault en "Claves del curso": el mismo `{store, reachable}` que la global |
| `GET /courses/{courseId}/provider-credentials` | Tarjetas de las keys del curso (mismo `ProviderCredentialCard`) |
| `POST /courses/{courseId}/provider-credentials` | Alta con alcance `COURSE`; la key va al Vault en la ruta del curso |
| `POST /courses/{courseId}/provider-credentials/connection-test` | Probar antes de guardar |
| `PATCH /courses/{courseId}/provider-credentials/{id}` | Nombre y configuración |
| `PUT /courses/{courseId}/provider-credentials/{id}/secret` | Probar y rotar |
| `DELETE /courses/{courseId}/provider-credentials/{id}` | Baja (409 si una función del curso la usa) |
| `POST /courses/{courseId}/provider-credentials/{id}/connection-test` · `/models` | Probar con la key guardada y registrar modelos (hasta 3) |
| `DELETE /courses/{courseId}/model-deployments/{id}` | Quitar un modelo de una key del curso |
| `GET /courses/{courseId}/model-deployments` | Todos los modelos globales habilitados más los de las keys del curso |
| `GET /courses/{courseId}/model-assignments` | Las cuatro funciones con `source: COURSE \| GLOBAL` y `activation_state` |
| `PUT /courses/{courseId}/model-assignments/{function}` | `{principal_model_deployment_id, backups[]}`; los respaldos solo para el Tutor |
| `DELETE /courses/{courseId}/model-assignments/{function}` | Vuelve a la configuración global |
| `GET /admin/course-model-overrides` | Qué cursos personalizan cada función (solo ADMIN) |

- `{courseId}` es el `course_cohort_id`, igual que en las rutas `/courses/{courseId}/…` que ya existen.
- Las rutas de curso reutilizan los mismos servicios que las globales, pasando el alcance. No se
  duplica la lógica.
- Los errores de regla (modelo de otro curso, tipo equivocado, proveedor repetido, demasiados
  respaldos) responden **400**, igual que la asignación global que ya existía.

## 9. Resolución del modelo y reglas por función

`ModelInvocationRequest` suma un `courseCohortId` opcional. Todos los que invocan ya lo tienen,
porque es la clave de partición obligatoria según AGENTS.md §2.

```
resolver(función, curso):
  si curso != null y hay override ACTIVE y enabled para (curso, función):
      cadena = principal del curso + respaldos del curso
  si no:
      cadena = principal global + respaldos globales
  para cada candidato: la credencial tiene que estar ACTIVE y ser GLOBAL o COURSE del mismo curso
  sin salto de la cadena del curso a la global (ADR-027 §5)
```

**Se usa exactamente lo que eligió el curso (HU 10113, 2026-10-16):**

- **Sin respaldos globales:** si el curso eligió el modelo de una función (fila `ACTIVE`), una
  falla no cae a los respaldos globales (`function_fallback_deployments`). Antes el moderador del
  curso sí caía. El Gateway lo pregunta con `FunctionModelAssignmentPort.courseOverrides`. El
  tutor tiene su propia cadena del curso.
- **El curso viaja en todas las llamadas:** el chat del material (`RagChatService`) abre el
  `AiCallScope` con el curso también al pedir la respuesta, no solo al vectorizar la pregunta.
  Antes la respuesta salía siempre con el tutor global.
- **Mismas reglas al asignar:** la asignación del curso exige además que el proveedor del modelo
  esté instalado y que el modelo sea del mismo proveedor que su key, como la global.
- **Pendiente:**
  - *Conservar el evaluador anterior mientras se calibra el nuevo (tarea 10137):* hoy
    `replace` pisa la fila y el curso vuelve al global hasta que el nuevo se activa. Guardar el
    anterior necesita una columna o una fila aparte, o sea una migración, que espera aprobación.
  - *Registrar la key de cada llamada en `ai_call_log` (tarea 10139):* se coordina con el PR 190.

### 9.1 Tutor

- Principal y hasta 2 respaldos, igual que en la configuración global.
- **La regla "de proveedores distintos" compara credenciales.** Hoy `ModelAssignmentService`
  compara `provider_key`, y con eso Groq y OpenRouter cuentan como el mismo proveedor. Tiene que
  quedar igual en lo global y en lo del curso.

### 9.2 Moderador

- El curso solo cambia el modelo que resuelve el residuo.
- La técnica clásica, la política y el corpus de moderación siguen siendo globales (ADR-012).

### 9.3 Evaluador

- Si un curso elige un modelo, la fila queda `PENDING_CALIBRATION` y **no se usa** hasta que
  pase la doble calibración de ADR-018: la base y la del curso, contra su golden set
  (`golden_set_families` con `scope = 'COURSE'`).
- Mientras tanto se usa el evaluador global. *Objetivo (tarea 10137, necesita migración):* seguir
  con el evaluador anterior del curso si tenía uno.
- **Cómo se calibra** (`CourseEvaluatorCalibrationService`):
  - Las corridas del curso (`POST /courses/{id}/calibrations` y las que salen de un borrador)
    calibran el evaluador que eligió el curso. Si el curso no eligió uno, calibran el candidato
    global, como antes. La calibración institucional sigue usando el candidato global.
  - Al activarse una calibración del curso (`CalibrationWorkflowService.activate`, que usan la
    activación normal y la histórica), la fila pasa a `ACTIVE` solo si se cumplen las tres:
    la corrida calibró **ese** modelo, el modelo tiene una calibración base `PLATFORM` en
    `PASSED` y la fila seguía `PENDING_CALIBRATION`. Si falta la base, la calibración del curso
    se activa igual (rúbrica, golden set y desafíos) y el evaluador queda pendiente.
  - Si el docente cambia de evaluador, la fila vuelve a `PENDING_CALIBRATION` y hay que calibrar
    de nuevo.
- El índice `model_deployments_one_global_evaluator_active` sigue mandando sobre el evaluador
  **global**. Lo del curso vive en la tabla de overrides.

### 9.4 Embeddings

- Solo se pueden elegir deployments con capacidad `embedding` y dimensión 768: `rag_documents` es
  `vector(768)`.
- Al cambiar el modelo de un curso se reindexan **solo los chunks de ese curso**. El worker de
  reindexado (`llm.rag.reindex.enabled`, ADR-026) tiene que filtrar por `course_cohort_id`.

### 9.5 Generador

Sigue siendo global en esta etapa.

## 10. Costos y consumo

- `ai_call_log` suma `credential_id` y `credential_scope` (en la misma migración que §6.1, si se aprueba).
- `ai_provider_funds` (fondos globales por proveedor) **descuenta solo las llamadas hechas con
  credenciales `GLOBAL`**.
- **Decidido (2026-10-14):** todo el consumo de un curso cuenta contra su `course_ai_budget`, con
  la key de la plataforma y con la key propia del curso. Se aplican las mismas reglas de
  presupuesto y de asignación por alumno (`student_ai_allocation`) en los dos casos.
- El reporte de consumo distingue el origen de la key ("Plataforma" o "Key propia del curso") a
  partir de `credential_scope`.

## 11. Errores (RFC 7807)

| Situación | HTTP | `type` sugerido |
|---|---|---|
| Key rechazada por el proveedor, o campos que faltan | 422 | `…/credential-invalid` |
| Nombre o `(protocolo, baseUrl)` repetido en el mismo alcance | 409 | `…/credential-duplicated` |
| Baja o quitar un modelo que una función usa | 409 | `…/credential-in-use` (con la lista de funciones y cursos) |
| Deployment de otro curso en un override | 422 | `…/deployment-out-of-scope` |
| Respaldos del Tutor con la misma credencial | 422 | `…/tutor-backups-same-credential` |
| Vault no disponible en un alta o una rotación | 503 | `…/secret-store-unavailable` (sin escribir nada) |
| Vault no disponible al invocar y sin caché | — | Falla ese candidato y se prueba el siguiente de la cadena. Se registra en `ai_call_log`. |

Ningún mensaje de error incluye la key: `ProviderInvocationGateway.redacted` se mantiene.

## 12. Configuración (actualizar ADR-003 §4 y `.env.example` en el mismo PR)

| Variable | Default | Uso |
|---|---|---|
| `LLM_CREDENTIALS_STORE` | `vault` | `local` solo con los perfiles `test` y `workbench`; fuera de ellos el servicio no arranca |
| `VAULT_ADDR` | — (obligatoria) | `https://tpi-vault.tail767776.ts.net:8200`. Mismo nombre que usa la plataforma. En local, `http://vault:8200` (Vault de desarrollo del compose). |
| `VAULT_CACERT` | `/vault/tls/ca.pem` | CA de la plataforma, montada de solo lectura |
| `LLM_VAULT_ROLE_ID_FILE` | `/vault/auth/role_id` | Archivo del alta del equipo |
| `LLM_VAULT_SECRET_ID_FILE` | `/vault/auth/secret_id` | Ídem |
| `LLM_VAULT_KV_MOUNT` | `secret` | Montaje KV v2 |
| `LLM_VAULT_PATH_PREFIX` | `tpi/g03/llm-providers` | Prefijo de rutas |
| `LLM_CREDENTIALS_CACHE_TTL` | `PT5M` | TTL de la caché; nunca más de 5 minutos |
| `LLM_CREDENTIALS_MASTER_KEY` | — | Sigue siendo obligatoria mientras haya credenciales `LOCAL` |

## 13. Seguridad

- La key entra una sola vez (`writeOnly`), se valida, se escribe en el vault y se descarta. No se
  guarda en logs, en métricas ni en la caché del navegador.
- `role_id`, `secret_id` y `ca.pem` no se commitean nunca. En el servidor viven en
  `~/llm-service/.vault/`, con permisos `0400`.
- Una credencial de curso solo se puede ver, usar o modificar desde ese curso. Toda consulta filtra
  por `scope` y `course_cohort_id`.
- Las altas, rotaciones y bajas quedan en la auditoría del Vault y en `updated_by_user_id` y
  `rotated_at` de la fila.
- Si se filtra un `secret_id`, se le pide a Identity uno nuevo y se revoca el viejo. Volver a hacer
  el alta del equipo **no** revoca las copias anteriores (`docs/vault-teams.md` de la plataforma).

## 14. Decisiones

| # | Pregunta | Respuesta |
|---|---|---|
| 1 | ¿Las llamadas con la key del curso cuentan contra `course_ai_budget`? | ✅ **Sí** (2026-10-14). Todo el consumo del curso cuenta, sea cual sea la key (§10). |
| 2 | ¿Qué modelos puede elegir el docente para su curso? | ✅ **Cualquier modelo global habilitado** (deployment `ENABLED` de una credencial `GLOBAL` activa) **y los que cargue con las keys de su curso** (2026-10-14). No hay una marca extra de "disponible para cursos". |
| 3 | ¿Quién entrega el `role_id` y el `secret_id` del servidor? | ⬜ G03 se dio de alta en el Vault el 2026-09-24. Primero, averiguar quién de G03 recibió esa entrega. Si nadie la tiene, pedirle a Identity (Tema 01, que opera el Vault) que corra `vault-onboard-team.sh g03`. |
| 4 | ¿De quién es una key de curso? | ✅ **Del docente que la cargó** ("Mis keys", 2026-10-16). La usa en cualquier curso donde sea docente activo y la rota una vez. Cada docente maneja solo las suyas. Ver §15. |
| 5 | ¿Una key por URL? | ✅ **No** (2026-10-16): solo el nombre es único por alcance (HU 10111). |
| 6 | ¿Paso único o tres pedidos? | ✅ **Paso único** (`POST /courses/{courseId}/ai-setup`, 2026-10-16). |
| 7 | ¿Qué modelos están habilitados? | ✅ **Los que habilita el admin o el docente** en sus keys (2026-10-16). Sin lista fija aparte. |
| 8 | ¿Fondos por proveedor o por key? | ✅ **Por key global** (2026-10-16). Los de por proveedor siguen para el histórico. |
| 9 | ¿Volver al evaluador global invalida la calibración del curso? | ✅ **Hay que recalibrar** (2026-10-16): se encola una corrida `MODEL_CHANGED` del curso. |

## 15. "Mis keys", paso único y lo demás del 16/10

Validación local posterior (2026-10-21): el recorrido key USER propia → cadena TUTOR por cohorte
→ principal/failover con GLOBAL se cubre en TeacherModelChainIT, preservando los servicios existentes.
Prioridades de respaldo 1–2 sin duplicados; máximo dos y credenciales distintas. No se amplía
test-model ADMIN a docentes. Ver [handoff frontend y consultas docentes](../contracts/equipos/docentes-ia-consumo.md).

Implementa la [enmienda de ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md#enmienda-del-2026-10-16-informe-keys-de-proveedores-de-ia-por-curso).
OpenAPI 3.15.0.

| Tema | Cómo queda |
|---|---|
| "Mis keys" (HU 10110) | Alcance `USER` con `owner_user_id` (V149, V150). `/api/llm/me/provider-credentials/**`, mismas formas que las del curso; solo usuarios con rol de docente. Vault: `users/{docente}/{id}`. |
| Quién puede asignar una key propia | Solo su dueño (422 "El modelo usa la key de otro docente"). `GET /courses/{id}/model-deployments` muestra los modelos globales, los del curso y los de las keys propias de quien mira, con `kind`, `credential_scope` y `mine`. |
| Paso único (HU 10109) | `CourseAiSetupService`: key nueva o propia, modelo y funciones en una transacción; si algo falla se borra del Vault la key nueva. Con `Idempotency-Key` (opcional) un reintento devuelve la primera respuesta; la huella del pedido no incluye la key. |
| Tope de "Probar conexión" (HU 10087) | `ConnectionTestRateLimiter`: ventana de un minuto por usuario, en memoria (`llm.providers.connection-test.max-per-minute`, 10). 429 `rate_limited` con `Retry-After`. Con varias réplicas el tope es por réplica. |
| Quién asignó | `assigned_by_user_id` y `assigned_at` en las asignaciones del curso (columnas que ya existían). |
| Evaluador anterior (tarea 10137) | `previous_model_deployment_id` (V151). Rige mientras el nuevo está `PENDING_CALIBRATION`; se limpia al activarse. |
| Recalibrar al volver a lo global | `RecalibrationTrigger.enqueueForCourseModelChange`: misma rúbrica y golden set de la calibración activa, motivo `MODEL_CHANGED`. |
| Fondos por key (tarea 10131) | `ai_provider_funds.credential_id` (V152). `GET /admin/consumption/credentials` y `PUT …/credentials/{id}/funds`. El consumo sale de `ai_call_log.credential_id`. |
| Key de cada llamada (tarea 10139) | El `Target` del Gateway lleva la key; `ai_call_log` guarda `credential_id` y `credential_scope`. |
| Fusible por key (HU 10086) | `Target.breakerKey()`: `proveedor:key`. Sin key conocida, por proveedor como antes. |
| Vault caído (HU 10088) | `SECRET_STORE_UNAVAILABLE`: el registro dice `SECRET_STORE_UNAVAILABLE` (no `PROVIDER_ERROR`) y la API responde 503 `secret_store_unavailable`. La key del principal del tutor se precarga antes de que corra su plazo. |
| Migraciones | V149 a V152, después de las V146 a V148 del PR 190 (economía durable), que esta rama incorpora. |

## 16. La key personal del docente: solo para su generador y el tutor (2026-10-21)

Implementa la [enmienda del 2026-10-21 de ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md#enmienda-del-2026-10-21-la-key-personal-solo-para-el-generador-y-el-tutor).
OpenAPI 4.7.0, migración V175.

| Tema | Cómo queda |
|---|---|
| De quién es | Del docente: la carga una vez en su cuenta ("Mis keys", `/me/provider-credentials/**`, sin cambios) y nadie más la ve. |
| Para qué se usa | Solo para dos usos, y solo en los cursos donde el docente la activa: **su generador** (preguntas y borradores que pide él) y **el tutor de los alumnos** del curso. La regla única es `PersonalKeyUse` (dominio), por `AiCallDomain`: el tutor, el @agente y el chat del material comparten la función TUTOR, pero solo el dominio `tutor` la admite. |
| Siempre con la key del sistema | @agente, chat del material (RAG), moderación (`MODERATOR`, `SOCIAL_MODERATION*`), embeddings e indexado, evaluador, corrector de respuestas abiertas, calibración y cualquier otra función. |
| Activación por curso | `GET /courses/{courseId}/personal-keys` y `PUT`/`DELETE /courses/{courseId}/personal-keys/{generator\|tutor}` con `{model_deployment_id}` de un modelo de chat de una key propia y activa. Tabla `llm.personal_key_course_activation` (V168). |
| Generador | Una activación por docente y curso; la usan solo sus pedidos (el dueño sale de `requested_by` del pedido o del actor de la regeneración, vía `AiCallScope`). Sin activación, la asignación global de siempre. |
| Tutor | Uno por curso: la última activación reemplaza a la anterior (lock por curso). Cualquier docente con escritura lo puede sacar. Los otros docentes ven de quién es (`owner_user_id`), nunca datos de la key. |
| Si la key falla | Generador: error explicado (`PersonalKeyFailureException`; el pedido termina `FAILED` con `failure_code=PERSONAL_KEY_FAILED`, sin reintentos ni caída a la key del sistema; una pregunta suelta queda fallida con el mismo texto). Tutor: el alumno sigue con la cadena del sistema (override del curso o global) ante cualquier falla, aunque la política de failover frenaría con el mismo protocolo; el dueño ve `last_failure_at` en `GET …/personal-keys`. Es una excepción explícita a "sin salto a lo global" (§9). |
| Control en el Gateway | `GatewayTargetRevision` es el único punto: toda llamada con una credencial USER que no sea la activada para ese dominio y curso responde `PersonalKeyNotAllowedException` antes de salir al proveedor. |
| Costos | No cuenta contra `course_ai_budget`, ni contra el saldo del alumno (la llamada corre fuera de `ProviderCostScope`), ni contra los topes diarios de `GatewayBudget`, ni contra `ai_provider_funds` (ya era solo GLOBAL). `ai_call_log` la registra con `credential_scope='USER'`. |
| Tope por alumno (tutor) | Lo que el alumno gastó con el tutor de una key personal en el curso (`ai_call_log`, dominio `tutor`, `credential_scope='USER'`) no puede superar su última `student_ai_allocation`; al llegar, sigue el tutor del sistema. Sin asignación, sin tope. Sin migración. La admisión económica del turno (si `ENFORCE` está prendido) sigue igual: el alumno necesita saldo de la plataforma para empezar el turno. |
| Reporte de consumo del curso | `GET /courses/{id}/ai-consumption`, `/domains` y `/timeseries` excluyen lo personal de los totales de la plataforma; el resumen lo informa aparte en `personal_keys`, agregado. |
| Funciones del curso | `PUT`/`DELETE /courses/{id}/model-assignments/{function}` y las escrituras de `/courses/{id}/provider-credentials/**` son solo de un usuario ADMIN (`CourseAuthorization.requireCourseAiAdmin`); el docente las ve. Un modelo de key personal responde 422 en las asignaciones del curso y en las globales. `GET /courses/{id}/model-deployments` ya no lista modelos de keys personales. |
| Paso único | `POST /courses/{id}/ai-setup` queda deprecado: responde 422 sin hacer nada. |
| Datos existentes | `PersonalKeyOverrideCleanup` corre al arrancar (idempotente, `LLM_PERSONAL_KEYS_CLEANUP_ENABLED`, default `true`): un principal de curso con key personal vuelve a lo global (el evaluador encola su recalibración) y el docente queda con su key activada para el tutor (si era el tutor) o para su generador; un respaldo se quita (queda para su generador); el evaluador anterior se limpia. Una asignación global con key personal solo se informa en el log para que la corrija un ADMIN. |
| Quitar la key o un modelo | Borra sus activaciones en todos los cursos. |

## 17. Modelo propio del corrector de preguntas abiertas (2026-10-23)

Implementa la [enmienda del 2026-10-23 de ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md#enmienda-del-2026-10-23-modelo-propio-del-corrector-de-preguntas-abiertas).
OpenAPI 4.15.0, migración V181.

| Tema | Cómo queda |
|---|---|
| Función | `OPEN_ANSWER_GRADER` admite modelo asignado (`ModelFunction.assignable()`) y se suma a las funciones que un curso personaliza (`CourseModelAssignmentService.COURSE_FUNCTIONS`). Su presupuesto diario propio (6000 llamadas, 5 USD) no cambia |
| Quién lo asigna | ADMIN: `PUT`/`DELETE /model-assignments/open_answer_grader` (global) y `/courses/{id}/model-assignments/open_answer_grader` (curso). El docente lo ve en `GET /courses/{id}/model-assignments` |
| Tipo de modelo | De chat. Un modelo de embeddings o de moderación responde 422, como en el resto de las funciones de texto |
| Activación | `ACTIVE` apenas se asigna: no hay calibración del corrector en este servicio. No encola la recalibración del evaluador del tutor |
| Qué modelo usa el corrector | `GatewayOpenAnswerJudge.modelFor`: el de `OPEN_ANSWER_GRADER` del curso si lo reemplazó y está activo; si no, el global; sin ninguno, el de `EVALUATOR` (curso y después global), como antes |
| Key | Siempre la del sistema (§16): un modelo de key personal responde 422 |

## 18. Modelo del agente de código (`CODE_AGENT`, 2026-11-11)

`code_agent` se asigna como el Tutor: global en `PUT /model-assignments/code_agent/candidates` (principal y hasta 2
respaldos, proveedores y credenciales distintos) y por curso en `PUT /courses/{id}/model-assignments/code_agent`; la
fila ACTIVE del curso reemplaza a la global y `DELETE` del curso vuelve a la global. No hay herencia: sin fila (curso ni
global) el agente de código queda deshabilitado y `GET .../candidates` responde 404 `LLM_MODEL_NOT_ASSIGNED`, aunque el
Tutor tenga cadena. No hay baja global (como el Tutor). Siempre usa la key del sistema (§16 no aplica). V235 solo
amplía los CHECK de función; no siembra filas.
