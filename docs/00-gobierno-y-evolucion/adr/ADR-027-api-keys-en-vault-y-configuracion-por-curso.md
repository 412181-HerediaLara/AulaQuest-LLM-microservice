# ADR-027 — API keys de proveedores en el Vault de la plataforma, con configuración global y por curso

- **Estado:** Propuesto (2026-10-14). Pasa a Aceptado cuando se aprueben, por separado, la
  migración, la dependencia `spring-vault-core` y los cambios de OpenAPI (ver
  [Aprobaciones](#aprobaciones-pendientes)). Hasta entonces no se escribe código.
- **Fecha:** 2026-10-14
- **Autores:** equipo G03
- **Épica:** EP-02 (AI Gateway, modelos y resiliencia)
- **Relación con otros ADR:** deja sin efecto la **etapa 2** del
  [borrador de adenda con Tema 12](../../contracts/equipos/tema-12-adenda-secretos-por-referencia-borrador.md)
  (Tema 12 escribiendo en el vault). Agrega variables de entorno, así que el mismo PR actualiza
  [ADR-003](ADR-003-estructura-multimodulo-y-variables-de-entorno.md) §4. Extiende la selección
  de modelo por curso de ADR-018 del
  [registro consolidado](../02-decisiones-y-pendientes.md) a las API keys.
- **Numeración:** ID local de la carpeta `adr/`. Se toma 027 porque 001–026 ya están usados.
- **Detalle técnico:** [Diseño](../../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md).
  **Pasos de implementación:** [Plan](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/plan-api-keys-vault-y-por-curso.md).

## Contexto

Nota de trazabilidad del cierre Sprint 3: el estado original y las enmiendas de este ADR
se conservan. #182/#205 ya están integradas; el estado técnico vigente se consulta en la
[arquitectura del Gateway](../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md).
La conexión opt-in al ledger conserva GLOBAL/COURSE/USER y no aprueba pagadores, tarifas,
débitos de fondos ni activación productiva. #206 se integró en 72c9ea364; el cierre conserva
sus reintentos, subcalibración e idempotencia corregida, sin redefinirlos.

### En el código (`origin/develop`, `310ff4be2`)

- Las credenciales de proveedor viven en `llm.provider_credentials`. El secreto se cifra con
  AES-256-GCM bajo `LLM_CREDENTIALS_MASTER_KEY` (`EncryptedSecretService`) y se descifra en un
  único lugar: `ProviderInvocationGateway.material()`.
- El ABM no tiene modificación: no hay `PUT` ni `PATCH`. Rotar una key obliga a crear una
  credencial nueva. Como `model_deployments.credential_id` tiene `ON DELETE RESTRICT`, eso implica
  recrear los deployments, reasignar las funciones y recalibrar el evaluador.
- Credenciales y asignaciones son **solo globales**:
  - `provider_credentials` no tiene curso;
  - `function_model_config` tiene `function` como clave primaria;
  - `GET /courses/{courseId}/model-deployments` devuelve la misma lista global para todos los cursos.
- Todos los endpoints de administración de modelos y credenciales exigen como llamador a
  `backoffice-service` con un scope M2M (`GatewayIdentitySupport.requireTrusted`). Un usuario ADMIN
  que llama desde el front a través del Gateway recibe 401.

### En la plataforma (servidor relevado el 2026-10-14)

- **Ya existe un Vault compartido.** Es HashiCorp Vault 2.1.1 con almacenamiento Raft y TLS
  firmado por una CA propia de la plataforma. Escucha en
  `https://tpi-vault.tail767776.ts.net:8200`, tiene KV v2 montado en `secret/`, autenticación
  AppRole y log de auditoría. Lo opera Identity desde `tpi-system-compose`. Desde el contenedor de
  llm-service responde inicializado y sin sellar. El nombre corto `tpi-vault` no resuelve desde el
  sidecar `mesh-llm`, así que hay que usar el FQDN.
- **G03 ya está dado de alta** (`registry/services.yml`: `llm-service`, `team: g03`).
  - Tiene la política `team-g03`: crear, leer, modificar y borrar en `secret/data/tpi/g03/*`, y leer, listar y borrar en `secret/metadata/tpi/g03/*`.
  - Tiene el AppRole `g03`: token de 1 h renovable hasta 4 h y `secret_id` sin vencimiento.
  - Nadie más puede leer ese espacio. Tampoco los operadores de Identity.
- El Vault Agent estándar del equipo solo vuelca `secret/tpi/g03/env` a un archivo `app.env`, y el
  servicio lo lee **al arrancar**. Sirve para secretos fijos, no para keys que cambian en runtime.
- `backoffice-service` (Tema 12) no está desplegado: el Gateway responde
  `No servers available for service: backoffice-service`.

## Decisión

1. **Las API keys se guardan en el Vault de la plataforma, y quien las escribe es `llm-service`.**
   - El front manda la key una sola vez, en `secrets` (`writeOnly`).
   - llm-service la valida con el adapter, la escribe en KV v2 y en la base guarda solo la referencia, la versión y la máscara.
   - Rutas:
     - `secret/tpi/g03/llm-providers/global/{credentialId}`;
     - `secret/tpi/g03/llm-providers/courses/{courseCohortId}/{credentialId}`.

2. **llm-service usa la API HTTP del Vault con el AppRole `g03`** (`spring-vault-core`).
   - El Vault Agent no se usa para las keys de proveedor.
   - Sí puede usarse, más adelante, para mover a `secret/tpi/g03/env` los secretos fijos de
     arranque (`LLM_CREDENTIALS_MASTER_KEY`, claves de moderación, contraseña de la base).

3. **Cada credencial tiene un alcance: `GLOBAL` o `COURSE`** (y `USER` desde la
   [enmienda del 16/10](#enmienda-del-2026-10-16-informe-keys-de-proveedores-de-ia-por-curso)).
   - Las globales las administra ADMIN.
   - Las de un curso las administra el docente activo de ese curso o ADMIN.
   - Una credencial de curso y sus modelos solo se pueden usar en ese curso.

4. **La asignación de modelos por función tiene una configuración global y un override por curso.**
   - Aplica a TUTOR, MODERATOR, EVALUATOR y EMBEDDING.
   - Al invocar, primero se busca la configuración del curso y, si no hay, la global.
   - El docente puede elegir para su curso **cualquier modelo global habilitado** y los modelos
     de las keys que cargue en su curso. No hay una marca extra de "disponible para cursos".
   - `GENERATOR` sigue siendo solo global.

5. **No hay fallback silencioso de una clave de curso a la clave global.**
   - Si el modelo de un curso falla, se prueban solo los respaldos que el curso configuró.
   - El curso puede elegir un modelo global como respaldo de forma explícita.
   - Así se evita que el consumo de un curso termine pagándolo la plataforma sin que nadie lo decida.

6. **Rotar conserva el `id` de la credencial.**
   - Rotar escribe una versión nueva en la misma ruta del vault.
   - Deployments, asignaciones y calibración quedan intactos.
   - Se agrega la "M" del ABM:
     - `PATCH` para nombre y configuración;
     - `PUT …/{id}/secret` para rotar.

7. **El front llama a llm-service a través del Gateway** (`/api/llm/**`), con el JWT del usuario.
   - llm-service autoriza por usuario: rol `ADMIN` para lo global, docente activo del curso o
     ADMIN para lo del curso.
   - La delegación por `backoffice-service` se mantiene, para no romper a ese consumidor.

8. **Todas las API keys van al Vault, sin excepción** (decidido el 2026-10-14).
   - No hay modo local para keys nuevas. `LLM_CREDENTIALS_STORE=local` solo se admite con los
     perfiles `test` y `workbench`, y fuera de ellos el servicio no arranca. Tampoco arranca sin
     `VAULT_ADDR`.
   - Las credenciales que siguen cifradas en la base (`secret_source = LOCAL`) se **migran solas**
     al arrancar (`LegacyCredentialSecretsMigration`): se descifran, se escriben en el Vault y se
     borra el cifrado. No hace falta volver a cargar ninguna key.
   - Las keys de moderación que hoy llegan por variable de entorno (`LLM_MODERATION_*_API_KEY`,
     `GROQ_API_KEY`) pasan a `secret/tpi/g03/env` con el Vault Agent estándar de la plataforma
     (plan, F8).
   - `LLM_CREDENTIALS_MASTER_KEY` sigue siendo necesaria mientras exista la siembra del modo fake y
     haya filas por migrar. Retirarla es un paso aparte (plan, F8).

## Enmienda del 2026-10-16 (informe "Keys de proveedores de IA por curso")

Decidido con el responsable de credenciales y Vault (Picco), a partir de la prueba de punta a punta del
16/10. Modifica los puntos 1, 3, 4 y 7; el resto sigue igual.

- **Punto 3, "Mis keys" (HU 10110):** se suma el alcance `USER`. La key es **del docente que la
  cargó** y la puede usar en cualquier curso donde sea docente activo; rotarla una vez la cambia en
  todos. Ruta: `secret/tpi/g03/llm-providers/users/{docente}/{credentialId}`. Cada docente maneja
  **solo las suyas**: no ve ni puede asignar la key de otro docente, aunque compartan el curso. Las
  keys `COURSE` que ya existen siguen funcionando igual.
  - El control de "docente activo" se hace al asignar. Si el docente deja el curso, la asignación
    sigue hasta que otro docente la cambie o vuelva a lo global (consultar Cursos en cada llamada
    agregaría una llamada de red por mensaje).
- **Punto 4, paso único (HU 10109):** `POST /courses/{courseId}/ai-setup` guarda o elige la key,
  registra el modelo y lo asigna a las funciones, todo o nada. Gana la última asignación y queda
  registrado quién la hizo y cuándo.
- **Modelos habilitados (HU 10112):** son los que habilita el admin (en sus keys globales) o el
  docente (en sus keys). No hay una lista fija aparte.
- **Una key por URL (HU 10111):** se quita; solo el nombre es único por alcance.
- **Fondos (tarea 10131):** se declaran por key global, no por proveedor.
- **Evaluador del curso (tarea 10137):** mientras uno nuevo espera su calibración rige el anterior
  del curso. Volver al evaluador global encola una recalibración del curso (`MODEL_CHANGED`).
- **Punto 5:** se refuerza: con un modelo elegido por el curso, ninguna función cae a los respaldos
  globales; el fusible es por key (HU 10086).
- **Punto 7:** la IA del curso acepta los roles reales de Cursos (`PROFESSOR`, `GESTOR`) y cambiarla
  exige permiso de escritura (HU 10108).

## Enmienda del 2026-10-21 (la key personal solo para el generador y el tutor)

Decidido con el responsable de credenciales y Vault (Picco). Modifica la enmienda del 2026-10-16
(punto 3, "Mis keys", y punto 4, paso único) y los puntos 1 y 7. Detalle en el
[Diseño §16](../../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md#16-la-key-personal-del-docente-solo-para-su-generador-y-el-tutor-2026-10-21).

- **La key personal es de la cuenta del docente**, la ve solo él y la activa por curso.
- **Se usa solo para su generador y para el tutor de los alumnos** del curso donde la activa. El
  @agente, el chat del material, la moderación, los embeddings, el evaluador, el corrector de
  respuestas abiertas y toda función de la plataforma usan siempre la key del sistema.
- **El tutor es uno por curso**: la última activación reemplaza a la anterior y cualquier docente con
  escritura lo puede sacar.
- **Si la key falla**: en el generador, error explicado sin caer a la key del sistema; en el tutor, el
  alumno sigue con el del sistema (excepción explícita al punto 5 para no dejar al alumno sin tutor).
- **Costos**: lo gastado con la key personal no cuenta contra el presupuesto del curso ni contra los
  topes de la plataforma y se reporta aparte; en el tutor rige un tope por alumno igual a su asignación.
- **Punto 7**: cambiar los modelos y las keys del sistema de un curso es solo de un ADMIN; el docente
  los ve. El paso único (HU 10109) queda deprecado.
- **Datos**: las asignaciones de curso que apuntaban a keys personales pasan a la key del sistema al
  arrancar, sin perder la key del docente donde ahora se permite.

## Enmienda del 2026-10-23 (modelo propio del corrector de preguntas abiertas)

Acordado por Discord entre LLM y Desafíos Teóricos, con visto bueno total de LLM (decisión D6 del
[registro del 2026-10-23](../../registro/2026-10-23-g03-corrector-con-rubrica-del-docente.md)). Detalle
en el
[Diseño §17](../../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md#17-modelo-propio-del-corrector-de-preguntas-abiertas-2026-10-23).

- **`OPEN_ANSWER_GRADER` se puede asignar global y por curso**, separado de `EVALUATOR`. Antes solo era
  un presupuesto y el corrector usaba el modelo del evaluador del tutor.
- **Lo asigna un ADMIN**, como el resto de las funciones del curso desde la enmienda del 2026-10-21; el
  docente lo ve. Siempre con la key del sistema.
- **Rige apenas se asigna**, sin calibración, y cambiarlo no recalibra el evaluador del tutor.
- **Sin asignación propia** (ni del curso ni global), el corrector usa el modelo de `EVALUATOR`, así que
  ningún ambiente cambia de comportamiento hasta que un ADMIN lo asigne.
- **Datos**: la migración `V181` solo amplía los `CHECK` de función de las dos tablas de asignación.

## Enmienda del 2026-11 (aislamiento por organización, PR 3)

Esta enmienda cambia el alcance de las decisiones 1 a 5: **ninguna credencial, modelo ni política
es ya de toda la plataforma**. Las secciones anteriores conservan su texto como historia; donde
dicen "global" hay que leer "de la organización". Detalle del modelo (M1 a M12) en
[arquitectura 22 — Aislamiento por organización](../../02-arquitectura-y-plataforma/22-aislamiento-por-organizacion.md).

- **`GLOBAL` es de una organización.** Se conserva el nombre para no romper el contrato; la
  pantalla lo muestra como "de la organización". La administra el ADMIN de esa organización y
  nadie más la ve ni la usa (un recurso ajeno responde 404).
- **Qué modelo se usa:** primero la configuración del curso; si no hay, la de su organización; si
  no hay, esa función queda sin IA. Nunca la key de otra organización ni una "de plataforma".
  `ProviderInvocationGateway.material()` rechaza una key que no sea de la organización de la llamada.
- **Un evaluador activo por organización.** La calibración es por modelo y rúbrica de cada
  organización y no se hereda.
- **Rutas del Vault (decisión 1):** las keys nuevas se guardan en
  `secret/tpi/g03/llm-providers/orgs/{organizationId}/global/{credentialId}` y
  `.../orgs/{organizationId}/courses/{courseCohortId}/{credentialId}`. Las keys anteriores conservan
  su ruta (`secret_ref` ya la guarda), las personales siguen bajo `users/{docente}/{id}` y una
  rotación reescribe la ruta que la credencial ya tiene. La política `team-g03` cubre
  `secret/data/tpi/g03/*`, así que no requiere coordinación nueva; falta verificarlo contra el
  Vault real.
- **Políticas por organización:** `rag_support_settings`, reintentos diferidos, retención de
  moderación, política y golden de moderación, corpus y topes. Una organización sin fila usa el
  valor por defecto del código.
- **Sin superadmin:** no se crean permisos nuevos. `/admin/**` exige organización igual que el
  resto; solo `GET /admin/model-adapters` (catálogo de adaptadores) es global.
- **Datos existentes:** pertenecen a la organización indicada por `EXISTING_DATA_ORGANIZATION_ID`
  (TUP); no hay un UUID escrito en las migraciones.

## Alternativas descartadas

| Alternativa | Por qué no |
|---|---|
| Tema 12 escribe en el vault y nos manda `secret_ref` (etapa 2 del borrador) | La política del Vault solo deja escribir en `secret/tpi/g03/*` al AppRole de G03; Tema 12 necesitaría nuestras credenciales. Además, Tema 12 no está desplegado y el ABM es nuestro. |
| Leer las keys con el Vault Agent (`app.env`) | El archivo se lee al arrancar. Cada alta o rotación exigiría reiniciar el servicio. |
| Agregar `course_cohort_id` a `function_model_config` | Cambia la clave primaria de una tabla que usan el gateway, los respaldos y la calibración. Una tabla aparte de overrides no toca lo que ya funciona. |
| Fallback automático de la clave del curso a la global | Traslada costos sin decisión explícita y oculta que la key del curso está rota. |

## Consecuencias

- **Positivas:**
  - la key no queda copiada en nuestra base;
  - rotar no rompe nada;
  - cada curso puede usar su propia cuenta de proveedor;
  - el front deja de depender de `backoffice-service`;
  - E-30 ("quién provee el gestor de secretos") queda resuelto para el entorno compartido: es el Vault de la plataforma.
- **Negativas:**
  - aparece una dependencia síncrona nueva con el Vault, mitigada con una caché con TTL de 5 minutos como máximo y con 503 explícito en las escrituras;
  - hay más superficie de autorización, porque los docentes pueden cargar keys;
  - hay más estados que probar.
- **Costos:**
  - todo el consumo de un curso cuenta contra su `course_ai_budget`, sea con la key de la plataforma o con la key propia del curso;
  - las llamadas con una credencial `COURSE` **no descuentan** los fondos globales de `ai_provider_funds`;
  - `ai_call_log` registra el alcance de la credencial (Diseño §10).
- **Límites conocidos:**
  - la política `team-g03` no permite escribir metadata de KV, así que `max_versions` es el default del montaje;
  - un `secret_id` filtrado no se revoca solo: hay que pedirle a Identity un `secret_id` nuevo y revocar el anterior.

## Aprobaciones pendientes

AGENTS.md §3 pide consultar antes de hacer cualquiera de estos cambios:

1. Migración de credenciales: alcance, origen del secreto, referencia y versión. Ver Diseño §6.1.
2. Migración de overrides por curso: `course_function_model_config` y
   `course_function_model_backups`. Ver Diseño §6.2.
3. Dependencias: `org.springframework.vault:spring-vault-core` en `app`, y
   `org.testcontainers:vault` con scope `test`.
4. OpenAPI: campos aditivos en la respuesta de credenciales y endpoints nuevos (Diseño §8).
5. Autorización por usuario en los endpoints de administración (Diseño §7).
