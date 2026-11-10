# 22 — Aislamiento por organización

> **Estado:** vigente desde el PR 3 del aislamiento (2026-11). Es la referencia del modelo
> completo. La historia de cada PR está en el registro:
> [PRs 1 y 2](../registro/2026-11-08-aislamiento-organizacion-pr1-pr2.md) y
> [PR 3](../registro/2026-11-09-aislamiento-organizacion-pr3.md). Las decisiones que cambian
> otras reglas están en la enmienda de
> [ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md#enmienda-del-2026-11-aislamiento-por-organización-pr-3)
> y en [fronteras de Créditos y API keys](fronteras-economicas-creditos-y-api-keys.md#aislamiento-por-organización-pr-3-2026-11).

## 1. Qué se buscaba

`llm-service` atiende a más de una organización (TUP y UBP) con una sola base. Hasta octubre de
2026 había una sola configuración de modelos, de topes y de fondos, y lo que un admin armaba
"para la plataforma" no pertenecía a nadie. Un ADMIN de UBP veía las keys y el consumo de TUP, y
UBP podía gastar una key de TUP.

El objetivo es que **cada organización funcione como si estuviera sola**:

1. **Pagos:** cada organización paga lo suyo. Los pagos no se mezclan.
2. **Datos:** nada cruza entre organizaciones, tampoco lo institucional. Un admin solo ve y opera lo
   de su organización.
3. **Datos de TUP:** se conservan. Todo lo que existía sin curso es de TUP.
4. **Datos de UBP en la base de `llm-service`:** son de prueba; no se borran, pero lo que deje de
   servir se regenera.

Se considera cumplido cuando, con dos organizaciones:

- ninguna llamada de una usa una key de la otra, ni por modelo principal ni por respaldo;
- agotar el tope de una no afecta a la otra;
- ninguna ruta `/admin` devuelve ni modifica datos ajenos, y lo ajeno responde el mismo 404 que lo
  inexistente;
- ningún worker procesa una fila con la configuración o la key de otra organización;
- los tests de guarda (sección 7) pasan con la lista de excepciones reducida a lo justificado.

## 2. Lo que no se hizo, y por qué

| Fuera de alcance | Motivo |
|---|---|
| Row Level Security o un esquema por organización | La skill de plataforma define columna y filtro en el SQL, y el SQL está escrito con `llm.` fijo |
| Rol de superadmin o permisos nuevos | Alcanza el ADMIN de cada organización; la skill reserva el acceso de plataforma para soporte auditado |
| Consumir un evento de creación de organizaciones | Los valores por defecto en código (M5) lo hacen innecesario |
| Mover las keys viejas de ruta en el Vault | `secret_ref` ya guarda la ruta de cada key |
| Reescribir el historial de consumo | Es un hecho contable: la fila queda como se registró |
| Borrado masivo de los datos de UBP | Descartable no obliga a borrar, y era lo más riesgoso que se podía agregar |
| Desplegar por etapas (columna, asignación y `NOT NULL` por separado) | Multiplicaba los PRs; se reemplazó por una migración transaccional por tema |

## 3. Cómo llega la organización a cada operación

```text
Usuario o servicio
   │  token firmado con org_id
   ▼
API Gateway ── escribe X-Organization-Id
   ▼
GatewayIdentityFilter / OrganizationReceivingFilter
   │  sin organización: 404 (también en /admin/** desde el PR 3)
   │  excepción única: /v1/help/manuals (manuales de la plataforma)
   ▼
OrganizationScopeContext (ThreadLocal + atributos del request)
   ├─ organizationFilter() / organizationForWrite() ── sin organización lanza una excepción → 404
   └─ optionalOrganizationFilter() ─────────────────── devuelve vacío
   ▼
Repositorios JDBC ── filtran en el SQL (nunca después de cargar)
```

Reglas de origen (M4):

- **Pedido HTTP:** la organización sale del header del Gateway. Un curso se registra en
  `llm.course_organizations` la primera vez que se lo ve, verificado contra Cursos
  (`CourseOrganizationRegistry`, `CourseOrganizationGateFilter`).
- **Worker o consumidor Kafka:** la organización sale de la fila o del curso de la fila.
  `RowOrganizationScope` la fija mientras se procesa y rechaza la fila si no puede resolverla.
  Los workers abren `OrganizationScopeContext.bindOrganization`.
- **Otro hilo de la misma llamada** (por ejemplo la llamada al proveedor con timeout):
  `AiCallScope.propagate` lleva la organización.
- **Sin organización:** se rechaza. No hay fallback a TUP ni a un "valor de plataforma".

En la base:

- `V196` agregó `organization_id` a toda tabla con curso y el trigger `fill_organization_id`, que
  completa la columna desde `course_organizations` cuando viene NULL.
- `V223` agrega a las tablas con organización el trigger `zz_require_organization_id`
  (`BEFORE INSERT OR UPDATE OF organization_id`), salvo las excepciones de la sección 6. **Una fila
  nueva de un curso que no está en `course_organizations` falla** en lugar de quedar con NULL.
  Es un trigger y no un `CHECK ... NOT VALID` porque Postgres evalúa un `CHECK NOT VALID` en cada
  `UPDATE`: una fila vieja con NULL dejaría de poder actualizarse (por ejemplo, al purgarla). Corre
  después de `fill_organization_id`, que completa la columna desde el curso (los triggers `BEFORE`
  van por orden alfabético, de ahí el prefijo `zz_`). Las filas viejas con NULL siguen
  actualizándose; lo que no se puede es ponerles NULL a propósito.

## 4. Decisiones del modelo (M1 a M12)

| # | Decisión |
|---|---|
| M1 | La key `GLOBAL` es de una organización. Se conserva el nombre `GLOBAL` para no romper el contrato; la pantalla la muestra como "de la organización" |
| M2 | **Qué modelo se usa:** primero la configuración del curso; si no hay, la de su organización; si no hay, esa función queda sin IA. Nunca una key ajena ni de plataforma |
| M3 | **Validación única al ejecutar:** `ProviderInvocationGateway.material()` rechaza con `FOREIGN_CREDENTIAL` una key que no sea de la organización de la llamada. La moderación social resuelve su key aparte (`AssignedModerationClassifiers`) y tiene su propio control |
| M4 | **De dónde sale la organización:** con curso, de `llm.course_organizations`, también en workers; sin curso, del contexto o de la fila; si no hay, se rechaza (sección 3) |
| M5 | **Valores por defecto, en dos clases.** *Contenido de catálogo* (plantilla de rúbrica de `V14`, cuatro skills de `V42`, etiquetas `CENTRAL`): `organization_id` NULL, solo lectura, con índice único parcial. *Ajustes* (`rag_support_settings`, `gateway_budget_policies`, `deferred_evaluation_policies`, `moderation_retention_policies`): el valor por defecto vive en código o en `application.yml`. La fila de la organización manda y las escrituras van siempre a esa fila. No se aplica a keys ni a modelos |
| M6 | `/admin/**` exige organización: se quitó `GatewayIdentityFilter.isPlatformRoute` y se eliminó `PlatformAuthoringScope` |
| M7 | Los topes diarios son por organización y por función, con los mismos valores por defecto para cada una |
| M8 | Las rutas `/admin/evaluator-models/**` siguen disponibles para el ADMIN, con el mismo control de organización que las demás |
| M9 | Cada PR declara en el OpenAPI los 404 que introduce (aditivo, consultado antes) |
| M10 | Las keys nuevas guardan la organización en la ruta del Vault (sección 5.4) |
| M11 | La key personal sigue al docente entre organizaciones: la paga el docente y no mezcla plata. La fila de consumo queda con la organización del curso |
| M12 | Lo que no es dato de nadie sigue global: `ai_model_price`, `model_adapters`, `legacy_v1_migration_inventory` |

Consecuencias aceptadas:

- **Una organización sin keys no tiene IA**, salvo sus keys de curso y las personales. Un trabajo
  en cola de una organización sin IA termina en un estado controlado, no reintenta para siempre.
- **Cada organización calibra su evaluador.** La calibración es por modelo y por rúbrica, así que
  no se hereda de TUP. Courses guarda su propio `calibration_status` y puede seguir mostrando
  calibrado un curso de UBP que dejó de estarlo.
- **PAR-14 se lee siempre por organización** (`/effective?organization_id=`). Se eliminó
  `PlatformThresholds`; la corrida institucional usa el PAR-14 de la organización que la encoló.
  Esto reemplaza el registro [par14-plataforma-sin-organizacion](../registro/2026-11-02-par14-plataforma-sin-organizacion.md).
- **Excepción a la skill `tpi-adopt-organizations`:** la skill asume bases vacías y prohíbe
  backfills. Conservar los datos de TUP lo requiere, y el `UPDATE` va dentro de Flyway con el
  placeholder `existing_data_organization_id`. Se avisó a Identidad y Usuarios.
- **Rollback:** no hay un paso intermedio reversible. Volver atrás de los PRs 2 o 3 significa
  restaurar el `pg_dump` previo al despliegue.

## 5. Cómo queda cada parte

### 5.1 Keys, modelos y plata (PRs 1 y 2)

| Parte | Regla |
|---|---|
| Keys (`provider_credentials`) | `CHECK (scope = 'USER' or organization_id is not null)`; nombre único por `(organization_id, display_name)`. Listado, edición, rotación, borrado, prueba, `discover-models`, `test-model` y `deployments` solo sobre keys propias; lo ajeno responde 404 |
| Configuración de modelos (`function_model_config`, respaldos, `function_fallback_deployments`) | Clave `(organization_id, function)`. Cadena principal, respaldos y fallbacks se resuelven en la organización de la llamada |
| Deployments (`model_deployments`) | Desde el PR 3 guardan `organization_id`, copiada de su key por el trigger `fill_deployment_organization_id` |
| Reemplazos por curso, overrides personales, recuperación de proveedores, promoción por calibración | En la organización del curso o de la llamada |
| Modelo de embeddings | Por organización |
| Topes del gateway (`gateway_budget_policies`) | Por organización y función (M7). El tope por defecto del evaluador está en `application.yml` |
| Fondos (`ai_provider_funds`), uso del gateway y créditos | Solo los de la organización; los movimientos de una key `USER` se leen en cualquier organización de su dueño |
| Consumo (`ai_call_log`) | Los informes muestran solo la organización; las filas viejas sin organización no se informan a nadie |
| Moderación social | Cada organización modera con su asignación. Sin asignación, el respaldo usa solo `onnx-toxicity`, nunca un clasificador pago con key de plataforma, y el chat no se bloquea |

### 5.2 Contenido institucional (PR 3)

| Parte | Regla |
|---|---|
| Plantillas de rúbrica (`rubric_families` `PLATFORM`) | De la organización o de catálogo (la plantilla de `V14`, `organization_id` NULL). Crear una versión a partir de una de catálogo crea una familia de la organización. `CHECK (organization_id IS NOT NULL OR scope = 'PLATFORM')` |
| Golden sets (`golden_set_families`) | `organization_id NOT NULL`. Los institucionales son de la organización; un curso solo copia bases de su organización, y las propuestas de actualización no cruzan |
| Perfil institucional (`institutional_calibration_profiles`) | Uno por organización (clave `organization_id`) |
| Corridas institucionales (`calibration_runs` `PLATFORM`) | Guardan la organización de quien las encola; si no la guardaron (historial), la de su key. Listado, detalle, idempotencia y promoción del perfil por organización |
| Asistentes de autoría institucional | El dueño de trabajos, bloqueo y gasto es la organización de la llamada (`InstitutionalOwner`), en lugar del curso simbólico de plataforma |
| Evaluador vigente, objetivo de calibración y tres slots de candidatos | Uno por organización (índices únicos por `organization_id`). Se quitaron el freno 409, el `pg_advisory_xact_lock` global y el filtro de `ae969`; el bloqueo es por organización |
| Skills del evaluador (`evaluator_skills`) | De la organización o de catálogo (cuatro de `V42`). `skill_key` sigue siendo única en todo el servicio: si la clave pedida la tiene otra organización, se guarda con un sufijo aleatorio, sin revelar que existe |
| Etiquetas (`evaluator_skill_catalog_tags`) | Únicas por `(organization_id, normalized_name)`. Las `CENTRAL` existentes son de catálogo; toda etiqueta que se escribe es de la organización que la escribe |
| Adopción de rúbrica institucional por curso | Con la organización del curso |

### 5.3 Políticas (PR 3)

| Parte | Regla | Sin fila propia |
|---|---|---|
| Política de RAG (`rag_support_settings`) | Una fila por organización (clave `organization_id`; salió `id = 1`) | 0.818 / 8 / 2 (calibración de `V145`) |
| Reintentos diferidos (`deferred_evaluation_policies`) | Vigente única por `(organization_id, evaluation_kind)`; el worker la lee con la organización de cada fila | 5 reintentos, 300 s a 14.400 s (D-117) |
| Retención de moderación (`moderation_retention_policies`) | Única por `(organization_id, incident_type, severity)`; la purga pide a la base los incidentes de cada organización | Valores de `application.yml` |
| Política de moderación (`moderation_policy_versions`, `moderation_policy_activations`) | Versionada por organización, clave `(organization_id, version)`. `ActivePolicyReloader` recarga cada 30 s la activa de cada organización | La del `application.yml` |
| Golden y exámenes de moderación | Versionados por organización | — |
| Corpus de moderación (`moderation_corpus_cases`, `moderation_corpus_audit`) | Caso único por `(organization_id, dataset, case_ref)`; la versión del corpus es por organización | — |
| Chat 1 a 1 del agente (`agent_chat_messages`) | Con la organización del curso | — |
| Benchmark RAG | Casos y corridas por organización; idempotencia por `(organization_id, idempotency_key)` | — |

Una llamada de moderación sin organización en el hilo (algún proceso de fondo) usa la política del
`application.yml`.

### 5.4 Vault (M10)

- Keys nuevas: `<prefijo>/orgs/<organización>/global/<id>` y
  `<prefijo>/orgs/<organización>/courses/<curso>/<id>`.
- Keys personales: siguen en `<prefijo>/users/<docente>/<id>`.
- Keys anteriores: conservan su ruta (`secret_ref` la guarda). Una rotación reescribe la ruta que la
  credencial ya tiene.
- La política `team-g03` cubre `secret/data/tpi/g03/*`. **Falta verificarlo contra el Vault real.**

### 5.5 Rutas `/admin`

- Todas exigen organización; sin ella responden 404 (OpenAPI 4.66.0 lo declara en todas).
- `AdminRouteOrganizationCoverageTest` clasifica cada handler como aislado, con el IT que lo
  prueba, o global con su motivo. El único global es `GET /admin/model-adapters` (M12).

## 6. Clasificación de tablas

`TableOrganizationCoverageIT` fija la lista de tablas sin `organization_id` y el motivo de cada
una. Al cerrar el PR 3 solo quedan dos grupos:

- **D. Heredan del padre** (`requireViaParent`): hijas de `provider_credentials`, `model_deployments`,
  `calibration_runs`, `calibration_drafts`, `calibration_required_resources`,
  `challenge_calibration_overlays`, `deferred_evaluations`, `evaluator_skills`,
  `gateway_economic_accounts`, `golden_set_families`, `rubric_families`, `moderation_incidents`,
  `published_evaluations`, `rag_documents`, `rag_benchmark_runs`, `shadow_runs`, `import_batches`,
  `authoring_requests`, `conversations`, `help_manuals` y `help_chat_sessions`;
  `credit_lots` y `credit_postings` (atadas por `V201` a tablas con organización);
  `course_evaluator_change_notices` y `pending_evaluations` (por el curso o su asignación).
- **E. Globales**: `ai_model_price`, `model_adapters`, `legacy_v1_migration_inventory`,
  `idempotency_requests`, `kafka_consumed_events`, `event_dead_letter`,
  `calibration_required_resource_sync_batches`, `moderation_provider_responses` y
  `flyway_schema_history`.

Tablas con `organization_id` que **pueden** tener NULL en filas nuevas (fuera del `CHECK` de
`V223`; la lista y su motivo están en el SQL y en `OrganizationRequiredSchemaIT`):

- Catálogo: `rubric_families`, `evaluator_skills`, `evaluator_skill_catalog_tags` y las tablas de
  skills de catálogo.
- `provider_credentials` (tiene su propio `CHECK`: solo las `USER` sin organización).
- Consumo, auditoría y eventos de plataforma: `ai_call_log`, `audit_events`, `event_outbox`.
- Deployments y calibraciones heredados: `model_deployments`, `calibration_runs`,
  `calibration_policies`, `calibration_verification_windows`, `evaluation_profile_snapshots`,
  `evaluator_availability_snapshots`.
- Moderación fuera de un pedido: `moderation_decisions`, `moderation_remoderation_queue` y
  `moderation_incidents` (un incidente sin curso, o de un curso sin registrar, queda sin organización).
- `help_manuals` (su `CHECK` por alcance: `PLATFORM` sin organización) y `evaluation_presets`
  (las plantillas `PUBLIC` no tienen curso; ver pendientes).

## 7. Tests que sostienen el aislamiento

| Test | Qué fija |
|---|---|
| `TableOrganizationCoverageIT` | Toda tabla de `llm` tiene `organization_id` o figura con su motivo (grupos D y E); todo padre nombrado tiene la columna |
| `AdminRouteOrganizationCoverageTest` | Toda ruta ADMIN está aislada (con el IT que lo prueba) o es global con motivo; una entrada vieja también falla |
| `OrganizationRequiredSchemaIT` | Una fila nueva sin organización se rechaza; toda columna `organization_id` tiene el `CHECK` salvo las excepciones |
| `WorkerOrganizationBindingCoverageTest` | Los workers fijan la organización de la fila |
| `AdminProviderOrganizationIsolationIT` | Keys, fondos y consumo (PR 1) |
| `ModelOrganizationIsolationIT` | Cadenas, M3, topes, créditos, reemplazos y moderación (PR 2) |
| `InstitutionalOrganizationIsolationIT`, `InstitutionalRubricAuthoringIT` | Rúbricas, golden sets, perfil, corridas y skills (PR 3) |
| `PolicyOrganizationIsolationIT`, `PolicyOrganizationSchemaIT` | Políticas de RAG, moderación, reintentos, benchmark y chat (PR 3) |
| `WorkerOrganizationIsolationIT` | Verificación manual y workers de calibración (PR 3) |
| `ModerationIncidentPurgeQueryIT` | La purga trae solo los incidentes de la organización pedida, también con organización nula |
| `VaultSecretStoreTest` | Rutas con organización y rotación en la ruta original |
| `FlywayUpgradePostgresTest` | `V218` con datos: placeholder inválido, keys `GLOBAL` sin organización y nombres repetidos. Las migraciones del PR 3 se prueban en base nueva con los ITs de esquema; no hay un caso con una copia de producción |

**Al escribir ITs:** `TestGatewayOrganizationFilter` completa el header ausente con la organización
de prueba; para probar "sin organización" hay que mandar el header en blanco. `AbstractIntegrationIT`
registra en `course_organizations`, solo en tests, el curso de cada fila nueva (trigger
`a_it_register_course`), así que un IT que quiera ver el rechazo real tiene que deshabilitarlo.

## 8. Migraciones y despliegue

| Migración | PR | Contenido |
|---|---|---|
| `V218__organization_owns_models_and_funds` | 2 | `organization_id NOT NULL` en configuración de modelos, respaldos, fallbacks, auditoría de cambio de proveedor, incidentes del evaluador, topes y fondos; `CHECK` y nombre único por organización en `provider_credentials` |
| `V221__organization_owns_institutional_content` | 3 | Perfil, skills, etiquetas, adopción por curso, familias de rúbricas y de golden sets |
| `V222__organization_owns_evaluator_models_and_policies` | 3 | `organization_id` en `model_deployments` con su trigger, índices únicos del evaluador por organización, políticas de RAG, reintentos, retención, moderación (política, golden, corpus), chat del agente e idempotencia del benchmark |
| `V223__require_organization_on_new_rows` | 3 | Trigger `zz_require_organization_id` en las tablas con organización, salvo las excepciones de la sección 6 |

Reglas de las migraciones:

- Cada una corre en una transacción: agrega la columna, asigna las filas y exige `NOT NULL`. Si
  falla, Postgres revierte y la base queda como estaba, pero el servicio no arranca.
- Con curso registrado, la organización sale de `course_organizations`. Sin curso o con un curso sin
  registrar, sale del placeholder `existing_data_organization_id`. Nunca hay un UUID escrito.
- `spring.flyway.placeholders.existing_data_organization_id=${EXISTING_DATA_ORGANIZATION_ID}`, sin
  valor por defecto. Las migraciones validan que sea un UUID y se cortan si no lo es.

Antes de desplegar cada PR con migración (lo hace una persona, a mano):

1. Desplegar en orden: PR 1, después PR 2, después PR 3. Nunca dos juntos.
2. Antes del PR 2: correr el `UPDATE` que asigna las keys `GLOBAL` sin organización a TUP (PR 1).
3. Definir `EXISTING_DATA_ORGANIZATION_ID` con el UUID de TUP en el `.env` del servidor.
4. Hacer `pg_dump` de la base.
5. Antes del PR 2: dejar habilitado `onnx-toxicity` y comprobar que TUP tenga asignada la moderación
   social.
6. Revisar que nadie haya tomado los números de migración desde el último merge.

Variables de entorno de los seeds: `DEV_ORGANIZATION_ID` (sin valor por defecto) la leen los seeds
de los perfiles `dev`, `test`, `demo` y `workbench` (`FakeFunctionDefaultsSeed`,
`InstitutionalCalibrationDemoSeed`, `ModerationCorpusSeeder`, `ModerationGoldenSeeder`; los dos
primeros además dependen de su propiedad de activación). Si uno de esos seeds corre y la variable
está vacía, el servicio no arranca. En producción (`prod`) no se lee.

## 9. Pendientes y límites conocidos

| Tema | Estado |
|---|---|
| Prueba manual con un ADMIN de cada organización por el gateway real | Pendiente (PR 3, punto 11) |
| Vault real | Falta comprobar que `team-g03` no devuelva 403 en `.../orgs/*` |
| Filas viejas con `organization_id` NULL (cursos que nunca se registraron) | Siguen existiendo y se pueden actualizar. Si se quieren eliminar, hay que asignarlas a mano; no hay una restricción que validar |
| `evaluation_presets` `PUBLIC` | Decidir si son de una organización o se comparten |
| `enqueueForCourseModelChange` | No está acotado a la organización |
| Consumidores Kafka y moderación de fondo | Pueden correr sin organización: la moderación usa el `application.yml` |
| Cursos sin registrar | Una fila nueva de un curso que no está en `course_organizations` falla. En la práctica el Gateway y los consumidores lo registran antes |
| Laboratorio con dos organizaciones | `RagSupportLabDefaultsSeed` solo baja los umbrales de filas existentes: una organización de laboratorio distinta de la del placeholder usa 0.818 / 8 / 2 y, con embeddings fake, el RAG se abstiene |
| Frontend (`2026-PIV-TPI-FE`) | Reaccionar a los 404 y 409 de `features/admin`, el estado "tu organización no tiene IA configurada" y los textos que dicen "plataforma" o "global" |
| `MULTI_ORG_MODE` | Algunos compose lo pasan, pero el código de `llm-service` no lo lee; el modelo no depende de él |
