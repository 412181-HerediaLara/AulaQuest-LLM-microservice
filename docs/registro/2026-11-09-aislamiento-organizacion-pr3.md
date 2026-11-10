# Aislamiento por organización, PR 3: contenido institucional, políticas y cierre

Fecha: 2026-11-09. Responsable: DiscaJulieta.
Rama: `feature/llm-org-institucional-politicas`, PR `2026-P4-BE/tpi-llm#454`, contra `develop`.
Sigue a los PRs 1 y 2 ([registro](2026-11-08-aislamiento-organizacion-pr1-pr2.md)). Es el último PR
del plan en el backend. El modelo completo y vigente está en
[arquitectura 22](../02-arquitectura-y-plataforma/22-aislamiento-por-organizacion.md).

## Qué pasaba

Después del PR 2 las organizaciones ya no compartían modelos, keys, topes ni fondos, pero seguían
compartiendo todo lo que un admin arma "para la institución":

- **Contenido institucional.** Las plantillas de rúbrica, los golden sets institucionales, el perfil
  de calibración institucional, sus corridas y las skills del evaluador no tenían dueño: un ADMIN de
  cualquier organización los veía y los podía operar.
- **Evaluador.** Había un solo evaluador vigente, un solo objetivo de calibración y tres slots de
  candidatos para todas. El PR 1 había puesto un freno (409 si lo que estaba en uso era de otra
  organización, con un `pg_advisory_xact_lock` global): la primera organización que ocupaba el
  evaluador lo retenía.
- **Políticas.** La política de RAG era una sola fila (`id = 1`); los reintentos diferidos, la
  retención de moderación, la política versionada de moderación, su golden y su corpus eran únicos.
  Cambiar cualquiera afectaba a todas las organizaciones.
- **Rutas de plataforma.** `GatewayIdentityFilter.isPlatformRoute` dejaba pasar `/admin/**` sin
  organización (salvo las de un curso), y `PlatformAuthoringScope` usaba un curso simbólico
  (`00000000-...`) como dueño de los trabajos institucionales.
- **Filas sin dueño.** Una fila nueva de un curso sin organización registrada quedaba con
  `organization_id` NULL y no la veía nadie (H10).
- **PAR-14.** La corrida institucional leía el PAR-14 de plataforma, sin organización.

## Regla vigente

Un commit por punto del planning, en orden. Los números de migración entre paréntesis son los de
cada commit original; al actualizar contra `develop` (que ya tenía `V219` y `V220`) pasaron a
`V221`, `V222` y `V223`.

### 1. Migración del contenido institucional (`e807a`, hoy `V221`)

- `institutional_calibration_profiles`: sale la columna `id` (fila única booleana) y la clave pasa a
  `organization_id`. La fila existente es de TUP.
- `evaluator_skills`: columna nueva. Las cuatro skills sembradas por `V42` (`code_quality`,
  `test_runner`, `student_autonomy`, `architecture_linter`) quedan de catálogo (NULL); el resto es de
  TUP.
- `evaluator_skill_catalog_tags`: las `CENTRAL` quedan de catálogo, las `CUSTOM` pasan a TUP. El nombre
  es único por `(organization_id, normalized_name)` con `NULLS NOT DISTINCT`.
- `course_institutional_adoption`: columna `NOT NULL` desde el curso; un curso sin registrar es de TUP.
- `rubric_families`: las de curso toman la organización del curso; las `PLATFORM` pasan a TUP salvo la
  plantilla de `V14` (`10000000-0000-0000-0000-000000000001`), que queda de catálogo.
  `CHECK (organization_id IS NOT NULL OR scope = 'PLATFORM')` e índice único de nombre para el catálogo.
- `golden_set_families`: columna `NOT NULL` (no hay golden sets de catálogo).
- La migración se corta si `EXISTING_DATA_ORGANIZATION_ID` no es un UUID.

### 2. Contenido institucional por organización (`a3522`)

- Las lecturas filtran en el SQL por la organización de la llamada: plantillas, golden sets
  institucionales, perfil, corridas y skills. Lo ajeno responde el mismo 404 que lo inexistente,
  también al versionar una plantilla o borrar un golden set ajeno (antes 409).
- El catálogo se lee desde todas y es de solo lectura: versionar una plantilla de catálogo crea una
  familia de la organización; toda etiqueta que se escribe es de quien la escribe.
- Las corridas institucionales guardan la organización de quien las encola. Las bases de golden set
  que copia un curso y sus propuestas de actualización se limitan a la organización del curso.
- Se corrigió el `ON CONFLICT` de etiquetas, que había quedado sin restricción única.
- `V221` también reasigna lo que dependía del dueño simbólico de plataforma: los trabajos de autoría con
  el curso `00000000-…` pasan a la organización de los datos existentes, y las corridas institucionales
  sin organización toman la de la key de su modelo (o la de los datos existentes).
- Clases: `RubricVersionRepository`, `JdbcInstitutionalRubricRepository`, `PlatformGoldenSetRepository`,
  `CourseGoldenSetRepository`, `GoldenSetUpdateProposalRepository`, `CalibrationRunRepository`,
  `InstitutionalCalibrationAdapter`, `InstitutionalCalibrationController`, `EvaluatorSkillRepository`,
  `VersionedSkillRepository`, `RubricTemplateService`, `PlatformGoldenSetService`,
  `CourseGoldenSetService`.

### 3. Sin plataforma (`86f10`)

- Se eliminó `PlatformAuthoringScope`. El dueño de los trabajos, el bloqueo y el gasto de los
  asistentes de autoría institucional es la organización de la llamada (`InstitutionalOwner`), que
  ocupa el lugar del curso en esas filas. `CourseAiGuard`, `JdbcPlatformAiUsage`,
  `GoldenCasesPackSource` y los controllers de autoría lo usan.
- Se eliminó `PlatformThresholds`. `Par14Thresholds.forInstitutionalRun()` lee el PAR-14 efectivo de
  la organización que el worker fijó; sin organización, falla con `SERVICE_UNAVAILABLE`. Un evento de
  PAR-14 de plataforma solo invalida la caché de cada organización. Esto reemplaza el registro
  [par14-plataforma-sin-organizacion](2026-11-02-par14-plataforma-sin-organizacion.md).

### 4. Workers (`14e65`)

- La expiración por tiempo (`CalibrationExpirationAdapter`) usa los días del perfil de la organización
  de cada corrida.
- El cambio de modelo (`RecalibrationTriggerService`) recalibra solo los cursos de la organización
  dueña del modelo.
- `CalibrationRunWorker`, `ShadowRunWorker`, los runners de autoría y `DeferredEvaluationRetryWorker`
  fijan la organización de la fila antes de procesarla.

### 5. Evaluador por organización (`905de0`, parte de hoy `V222`)

- `model_deployments` guarda `organization_id`, rellenada con la de su key y mantenida por el trigger
  `fill_deployment_organization_id` (`BEFORE INSERT OR UPDATE OF credential_id`).
- Los tres índices únicos globales (evaluador activo, objetivo de calibración, slot de candidato)
  pasan a ser por organización, con `NULLS NOT DISTINCT` para los deployments heredados sin key.
- Se quitaron el freno 409, el `pg_advisory_xact_lock` global y el filtro de `ae969`. Altas,
  activaciones y selecciones de una organización se ordenan con un bloqueo por organización
  (`llm:evaluator-slots:<organización>`) en la transacción del llamador.
- `active()`, `calibrationTarget()`, `activeCandidate()`, `EvaluatorDeploymentAdapter` y
  `ChallengeSubcalibrationRepository` leen el de la organización. Sin organización conocida,
  `activeCandidate` no devuelve ninguno.
- **Clave de skill.** `skill_key` sigue siendo única en todo el servicio (cambiarla era muy caro: la
  referencian muchas tablas). Si la clave pedida la tiene otra organización, la skill se crea o se
  clona con un sufijo aleatorio y no se revela que existe. Una clave repetida dentro de la propia
  organización sigue respondiendo 409.

### 6. Migración de políticas (`b5a91`, resto de hoy `V222`)

- `rag_support_settings`: sale `id = 1` y la clave pasa a `organization_id`.
- `deferred_evaluation_policies`: vigente única por `(organization_id, evaluation_kind)`.
- `moderation_retention_policies`: única por `(organization_id, incident_type, severity)`.
- `moderation_golden_versions`, `moderation_golden_version_cases`, `moderation_exam_results`,
  `moderation_policy_versions`, `moderation_policy_activations`: son append-only (`prevent_mutation`),
  así que la columna se agrega con `DEFAULT` (no dispara el trigger) y después se quita el default.
  Las claves y claves foráneas pasan a `(organization_id, version)`, y la idempotencia de las
  activaciones es por organización.
- `moderation_corpus_cases`: caso único por `(organization_id, dataset, case_ref)`;
  `moderation_corpus_audit` con organización e índice por versión de la organización.
- `agent_chat_messages`: organización del curso y el trigger `fill_organization_id`.
- `rag_benchmark_runs`: idempotencia por `(organization_id, idempotency_key)`.
- Todas las filas existentes son de TUP.

### 7. Código de políticas (`535a9`)

- RAG (`RagSupportSettingsRepository`): lee y escribe la fila de la organización (upsert); sin fila,
  0.818 / 8 / 2.
- Reintentos diferidos: `DeferredEvaluationRepository.currentPolicy()` por organización (sin fila: 5
  reintentos, 300 s a 14.400 s). `DeferredEvaluationRetryWorker` la lee por cada fila, con la
  organización ya fijada.
- Moderación:
  - Política activa: `ActivePolicyReloader` recarga cada 30 s la activa de cada organización y
    `ReloadableSeverityClassifier` usa la de la organización de la llamada; sin una propia, la del
    `application.yml`.
  - Golden, exámenes y corpus por organización, con su candado de escritura por organización.
  - Retención: `ModerationPurgeService` aplica la política de cada organización a sus incidentes.
  - Los seeders de desarrollo siembran solo `DEV_ORGANIZATION_ID`.
- Chat del agente (`JdbcAgentChat`), benchmark RAG, reprocesamiento de incidentes de skills y
  adopción institucional filtran por organización.
- Se cerró `GET /admin/rag/benchmark/runs/{id}`, que devolvía corridas de otra organización.

### 8. Exigir organización (`d20c0`, hoy `V223`)

- Se quitó `GatewayIdentityFilter.isPlatformRoute` (M6): `/admin/**` sin organización responde 404.
  Solo `/v1/help/manuals` sigue sin pedir organización (manuales de la plataforma).
- `V223` recorre las tablas de `llm` con `organization_id` nullable y les agrega el trigger
  `zz_require_organization_id` (`BEFORE INSERT OR UPDATE OF organization_id`), salvo las
  excepciones listadas en el SQL (catálogo, `provider_credentials`, consumo, auditoría, eventos,
  deployments y calibraciones heredados, moderación fuera de un pedido (incidentes sin curso incluidos), `help_manuals` y
  `evaluation_presets`). Originalmente era un `CHECK ... NOT VALID`, pero Postgres lo evalúa en
  cada `UPDATE` (se probó): una fila vieja con NULL, como un incidente de moderación, no se habría
  podido purgar. El trigger no toca ni bloquea el historial.
- Cierra H06 y H10 del [registro de permisos del 2026-10-30](2026-10-30-permisos-aislamiento-organizacional.md).

### 9. Vault (`a3ba6`, M10)

- `VaultSecretStore`: las keys nuevas van a `<prefijo>/orgs/<organización>/global/<id>` o
  `.../courses/<curso>/<id>`. Las personales siguen en `users/<docente>/<id>`.
- Una rotación reescribe la ruta que la credencial ya tiene (`SecretSlot.current`). Las keys viejas no
  se mueven.
- `LegacyCredentialSecretsMigration` pasa la organización y el dueño de la credencial.

### 10. Documentación (`edf47`)

Enmienda a ADR-027, sección nueva en `fronteras-economicas-creditos-y-api-keys.md` y cierre de H06 y
H10.

### Después del punto 10

- **`1e46a`, merge `068b0` y cuatro commits de tests** (`b04a3`, `b8841`, `ee8ea`, `6e0b5`):
  renumeración de migraciones contra `develop`; cada IT parte sin objetivo de calibración, evaluador
  activo ni trabajos de autoría que haya dejado otro IT (eran fallas por orden de ejecución).
- **`9564e` revisión propia:** el detalle de una corrida institucional filtra por organización en el
  SQL (`platformById`); la purga de moderación pide a la base solo los incidentes de cada
  organización; `SkillVersionPort.keyInUse` pasa a ser abstracto.
- **`d3eb5` contrato (M9):** OpenAPI 4.59.0.

## Contratos y datos

- **OpenAPI 4.66.0, aditivo.** Las 67 operaciones `/admin` que no lo tenían declaran `404`. El
  changelog deja sin efecto el 409 por organización de la 4.55.0 y documenta la clave de skill con
  sufijo. Sin cambios en cuerpos ni eventos.
- **Migraciones `V221`, `V222` y `V223`.** Sin UUID escrito: lo existente sin curso pasa a la
  organización del placeholder `existing_data_organization_id`. Misma excepción a la skill
  `tpi-adopt-organizations` que `V218`.
- **Comportamientos que cambian:**
  - Una fila nueva de un curso que no está en `course_organizations` falla (antes quedaba con NULL).
  - Una organización sin política propia de RAG, reintentos o retención usa los valores por defecto.
  - UBP no hereda el evaluador, el perfil ni las calibraciones de TUP.
  - Una clave de skill tomada por otra organización devuelve 201 con otra clave en lugar de 409.

## Pruebas

TDD con dos organizaciones. Nuevos o ampliados:

- `PolicyOrganizationSchemaIT` y `PolicyOrganizationIsolationIT`: políticas de RAG, moderación
  (política, golden, corpus, retención), reintentos, benchmark y chat.
- `InstitutionalOrganizationIsolationIT` e `InstitutionalRubricAuthoringIT`: rúbricas, golden sets,
  perfil, corridas, skills y catálogo.
- `WorkerOrganizationIsolationIT`: verificación manual y workers de calibración.
- `OrganizationRequiredSchemaIT`: fila nueva sin organización rechazada; toda columna tiene el `CHECK`
  salvo las excepciones.
- `ModerationIncidentPurgeQueryIT`: la consulta de la purga contra Postgres, también con organización
  nula.
- `VaultSecretStoreTest`: rutas con organización y rotación.
- `GatewayIdentityOrganizationContextTest`: `/admin/**` sin organización.
- Tests de guarda: `TableOrganizationCoverageIT` y `AdminRouteOrganizationCoverageTest` quedan solo
  con los grupos D y E y sin las constantes "PR 4".

Los ITs del punto 7 se escribieron después del código, así que no se vieron fallar antes.

Gate de AGENTS.md §6.D sobre `6e0b5`, con la rama al día con `develop`: `./mvnw verify
-DforkCount=4` con 10.918 unitarios y 2.194 ITs sin fallas, 0 violaciones de Checkstyle y PMD, 96,2 %
de cobertura de líneas en `app`. Sobre `9564e` y `d3eb5` se corrieron los tests de las clases tocadas,
cuatro ITs y los 366 tests de contrato; el gate completo queda para antes del push.

No se verificó: la compilación de cada commit por separado, un entorno desplegado, el Vault real y la
migración con una copia de la base de producción.

## Antes de desplegar

1. Desplegar primero el PR 2; nunca juntos.
2. Cargar `EXISTING_DATA_ORGANIZATION_ID` con el UUID de TUP en el `.env` del servidor.
3. Hacer `pg_dump` de la base. Volver atrás significa restaurarlo.
4. Revisar con `develop` que nadie haya tomado `V221` a `V223`.

## Prueba manual (punto 11, a cargo de una persona)

Con un ADMIN de TUP y uno de UBP, por el gateway real:

1. **RAG:** TUP cambia `support-policy`; UBP ve el valor por defecto y no cambia.
2. **Moderación:** lo creado por TUP en corpus y golden no aparece en UBP; un `PATCH` o `DELETE` de un
   id de TUP desde UBP responde 404.
3. **Rúbricas, golden sets y skills:** cada uno ve lo suyo y el catálogo; editar una plantilla de
   catálogo crea una propia.
4. **Evaluador:** activar uno en UBP no cambia el de TUP; una organización sin evaluador no usa el de
   la otra.
5. **`/admin` sin organización:** responde 404.
6. **Vault:** una key nueva se escribe en `.../orgs/<organización>/...`, su rotación queda en la misma
   ruta y `team-g03` no responde 403.
7. **Datos de TUP:** con la base restaurada de un `pg_dump`, rúbricas, políticas y keys de TUP siguen
   visibles para TUP.
8. **Fila sin dueño:** el alta de material de un curso sin organización registrada falla con un error
   controlado.

## Decisiones y seguimiento

- **`skill_key` no cambia de clave** (ver punto 5).
- **Dos migraciones en un archivo.** El evaluador (punto 5) y las políticas (punto 6) quedaron en
  `V222` porque nacieron antes del merge.
- **Pendientes** (detalle en [arquitectura 22, sección 9](../02-arquitectura-y-plataforma/22-aislamiento-por-organizacion.md#9-pendientes-y-límites-conocidos)):
  prueba manual; Vault real; alcance de `evaluation_presets` `PUBLIC`;
  `enqueueForCourseModelChange`; procesos de fondo sin organización; seeds de laboratorio con dos
  organizaciones; ajuste del frontend.
