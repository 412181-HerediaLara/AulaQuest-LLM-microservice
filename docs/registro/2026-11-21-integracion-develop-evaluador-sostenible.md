# Integración de `origin/develop` en `feature/evaluador-sostenible` (llm-service)

- **Fecha:** 2026-11-21
- **Responsable:** agente de integración (worktree `~/wt/ws-1a`), bajo la coordinación del dueño del merge
- **Base común:** `fce50c3f7`. `origin/develop` = `fde65efea`.
- **Estado:** merge en curso, **sin push**. El commit de merge sale solo cuando el gate de calidad esté en verde.

## 1. Decisiones de integración

1. **Migraciones (+8 sobre develop).** Las migraciones propias se renumeraron, sin tocar SQL, según lo autorizado por el dueño. V294→V302, V295→V303, V296→V304, V297→V305, V298→V306, V299→V307, V300→V308, V301→V309, V302→V310, V304→V312, V305→V313, V306→V314, V307→V315, V308→V316, V309→V317, V310→V318, V311→V319. develop conserva V293, V294, V295, V300 y V301. Quedan huecos en V296–V299 y V311 (Flyway admite huecos). Verificado: no hay versiones duplicadas en `db/migration`.
2. **Tope de salida de calibración propio, con valor por defecto del evaluador.** `llm.calibration.max-output-tokens` gobierna la calibración. Si nadie lo define, cae a `llm.evaluation.max-output-tokens`. Esto resuelve la contradicción de `EvaluationOutputCapConsistencyTest` (develop afirmaba que la propiedad se compartía; nuestra rama, que estaba separada). El test del caso se reemplazó por dos pruebas: el default toma el del evaluador, y la propiedad propia gana si se define.
3. **Aviso de candidato archivado con equipo certificado.** Según el informe de resolución, el aviso suma los campos aditivos `certified_team` y `switch_allowed`, y un SWITCH sobre un equipo certificado se rechaza con **409**. Verificación de este registro: pendiente, junto con los tests de avisos.
4. **Contratos con versiones nuevas.** OpenAPI **4.120.0** (base 4.105.0; develop 4.112.0; nosotros 4.119.0) y AsyncAPI **9.31.0** (base 9.25.0; develop 9.26.0; nosotros 9.30.0). Se unen los changelogs de ambos lados. Las entradas con números repetidos (4.112.0 y 4.107.0 aparecen en ambas ramas con contenido distinto) **siguen pendientes de revisión del dueño del contrato**: no tengo verificado el orden final del changelog.

## 2. Dos diffs por archivo conflictivo

Convención: **A** = `git diff origin/develop -- <archivo>` (lo que queda de nuestra rama en el archivo final). **B** = `git diff HEAD -- <archivo>` (lo que trae develop respecto de nuestra rama). Líneas cambiadas de cada lado según `grep -c '^[+-][^+-]'` sobre el diff.

| Archivo | A (nuestro) | B (de develop) | Resolución |
|---|---|---|---|
| `application/service/ModelInvocationService.java` | 209 | 45 | Se conservan ambos: `InvocationExtras` y perfil certificado, más `AgentPrompt`, `invokeAgentWithStudentKey`, `systemKeyOnly` y `requireTutorPolicy()` de develop. |
| `test/.../adapter/in/web/OpenApiContractTest.java` | 48 | 88 | Versiones y changelog unidos. Versión 4.120.0. |
| `test/.../application/EvaluationOutputCapConsistencyTest.java` | 86 | 55 | Ver decisión 2. |
| `test/.../configuration/RequestIdAsyncApiContractTest.java` | 2 | 2 | AsyncAPI 9.31.0. |
| `test/.../it/AllEndpointsRequireIdentityIT.java` | 39 | 16 | Inventario en revisión (ver §4). |
| `test/.../it/ByokMigrationUpgradeIT.java` | 4 | 4 | Head 319 con la numeración nueva. |
| `test/.../it/CreditMarketChannelIT.java` | 4 | 5 | `migrationsExecuted` con la numeración nueva. |
| `test/.../it/GatewayEconomicUpgradeIT.java` | 45 | 47 | Listas de versiones aplicadas unidas. |
| `test/.../it/V300MigrationIT.java` | 0 | 187 | Queda la versión de develop (prueba su V300). Nuestra prueba de V300 pasó a `V308MigrationIT.java` (sin pérdida). |
| `test/.../provider/openai/OpenAiCompatibleSessionHeaderTest.java` | 0 | 6 | Versión de develop. Su método `withoutSessionHeaderInvokeSendsNoSessionHeader` se renombra a `...OnlyAuthorizationContentTypeAndUserAgent` (develop lo cubre con más aserciones). |
| `test/.../provider/openai/OpenAiCompatibleStableSessionIdTest.java` | 0 | 4 | Se conserva la aserción de User-Agent de develop. |
| `docs/contracts/llm-service.asyncapi.yaml` | 212 | 119 | Unión de operaciones y eventos. Versión 9.31.0. |
| `docs/contracts/llm-service.openapi.yaml` | 2170 | 414 | Unión de operaciones. 4.120.0. Ver §4 sobre las 60 podadas. |
| `docs/registro/README.md` | 7 | 16 | Unión de filas de ambos lados, nota de numeración. |

Nota: `V294SingleSkillSystemIT` → `V302SingleSkillSystemIT` y `V310MigrationIT` → `V318MigrationIT` son renombres de git dentro de nuestra rama, no pérdidas.

## 3. Tests de la rama que el merge eliminaba (procedimiento del coordinador)

Criterio: si nuestra rama agregó o modificó el test, se restaura y se adapta; si estaba en la base y nuestra rama no lo tocó, se acepta la eliminación de develop y se registra su commit de origen.

Los 16 casos vienen de la comparación contra la base `fce50c3f7` (`git show base:<archivo>` y `git log base..HEAD -S<método>`). **Ninguno** fue agregado ni modificado por nuestra rama.

| Test | Archivo | ¿En la base? | ¿Lo tocó nuestra rama? | Decisión | Commit de develop |
|---|---|---|---|---|---|
| `archiveCandidateDelegatesToRepository` | `adapter/in/web/ProviderCredentialControllerCoverageTest` | sí | no | B: aceptar | `c82d9c691` archivar notifica a cursos fijados |
| `withoutAConversationTheMessagesAreTheDefaultOnes` | `adapter/in/web/agent/NotebookControllerTest` | sí | no | B: aceptar | `82384f5e6` quita la conversación por defecto implícita |
| `nonTutorInvocationKeepsTheStandardDeploymentLookup` | `adapter/out/ai/LangChain4jModelAdapterTest` | sí | no | B: aceptar | `40b97faee` invoca modelo de curso aunque el candidato esté archivado |
| `removingAFreeProviderDeletesItsKeyFromTheVaultArchivesItsModelsAndDisablesIt` | `application/service/ProviderCredentialAdminServiceTest` | sí | no | B: aceptar | `d30a30816` borra la key de Vault solo tras confirmar el retiro |
| `aModelWithUnknownRetentionOnlyServesTheTutorUnlessTheAdminAcceptedIt` | `application/service/StudentKeyRoutingTest` | sí | no | B: aceptar | `ecc3eda98` el tutor queda fuera de las keys del alumno |
| `aProviderAdmittedForCodeAgentButNotForTutorIsSkippedOnlyForTheSocraticLevel` | `application/service/StudentKeyRoutingTest` | sí | no | B: aceptar | `ecc3eda98` |
| `theSocraticTutorUsesTheModelPinnedForTutorAndAskAndAgentTheOneForCodeAgent` | `application/service/StudentKeyRoutingTest` | sí | no | B: aceptar | `ecc3eda98` |
| `aStudentCannotGoOverTheLimitOfOwnSources` | `application/service/notebook/NotebookSourceServiceTest` | sí | no | B: aceptar | `ebfc544c8` revisión de costos y límites de keys de alumno |
| `assistedProsePassesUntouched` | `domain/ai/AssistanceGuardTest` | sí | no | B: aceptar | `a1a5b608a` cambia la regla de prosa del agente |
| `aStudentWithoutQuestionsLeftTodayGetsA429WithRetryAfter` | `it/AgentChatHttpIT` | sí | no | B: aceptar | `36311f99d` límites de curso y key de alumno |
| `aModelIsPinnedPerProviderAndFunctionAndAbsentFunctionMeansCodeAgent` | `it/CourseStudentKeyPolicyIT` | sí | no | B: aceptar | `ecc3eda98` |
| `aPinnedModelThatIsNoLongerEnabledIsReportedInvalidAndCannotBeSavedAgain` | `it/CourseStudentKeyPolicyIT` | sí | no | B: aceptar | `ecc3eda98` |
| `onlyWhatTheAdminEnabledForEachFunctionIsOfferedAndPinned` | `it/CourseStudentKeyPolicyIT` | sí | no | B: aceptar | `ecc3eda98` |
| `aStudentCannotKeepMoreThanTheLimitOfOwnSources` | `it/NotebookSourcesIT` | sí | no | B: aceptar | `564cf4eff` separa topes de enlaces/notas y archivos |
| `theSocraticTutorUsesTheStudentKeyWithTheModelPinnedForTheTutorAndAskAndAgentTheOneForTheCodeAgent` | `it/StudentKeyAssistantIT` | sí | no | B: aceptar | `ecc3eda98` |
| `aProviderAdmittedForTheCodeAgentButNotForTheTutorIsSkippedOnlyForTheSocraticLevel` | `it/StudentKeyChainIT` | sí | no | B: aceptar | `ecc3eda98` |

Paso 4 (cobertura): el commit de develop declara el cambio de comportamiento en cada caso. **No verifiqué test por test** que otro test de develop cubra la misma regla. Queda como pendiente de revisión del dueño de ese comportamiento. Los archivos de test siguen existiendo en develop, con otros métodos.

Nota: el número de tests afectados es **16**, no 14 como figuraba en la consulta inicial.

## 4. Hallazgos que no se resuelven en este merge

- **Poda de 60 operaciones (decisión 19 y armado asistido).** Se confirmó que están en develop, fuera de nuestra rama y del árbol mergeado. No quedan referencias en tests ni en código de este repo. **Pero el front de develop sí las llama** en `src/app/features/course-calibration/data-access/` (`course-calibration-api.ts` líneas 426, 611, 639, 681, 727; `institutional-offer-api.ts`; `overlays-api.ts`). El cuerpo del commit `6093a9efd` dice que el front no las usa: eso no se sostiene para varias. Decisión pendiente del dueño: reponer las rutas o coordinar el retiro en el front.
- **`AllEndpointsRequireIdentityIT`, `INVENTARIO_ESPERADO = 471`.** El valor no está verificado: el comentario del test admite "3 más que no identifiqué". Pendiente de medir con la ejecución real del IT tras el gate. Las 60 operaciones podadas no aparecen en el contrato mergeado (que tiene 468 operaciones: 458 de nuestra rama más 10 de develop).
- **Documentación de inventario obsoleta.** `docs/contracts/inventario-autorizacion-endpoints.md` sigue listando los endpoints de `EvaluationPresetController` que la poda retiró. No se toca en este merge.

## 5. Gate

Pendiente. Se corre `./mvnw -B -o -DskipTests verify` (Checkstyle y PMD en la fase `verify`) bajo `tpi-limited` con `TPI_LIMIT_WORKERS=2` y `TPI_LIMIT_JAVA_HEAP=4g`. Está en cola por RAM. Los resultados se anotarán aquí al terminar.

---

## Tercera integración con `develop` (2026-11-21, `origin/develop` `93517b0e9`)

### Renumeración de migraciones (V305–V325)

`develop` incorporó `V303__notebook_platform_settings.sql` y `V304__notebook_course_settings_schedule_and_switches.sql`. Además, cuatro migraciones propias (`V283`, `V284`, `V285`, `V287`) quedaban por debajo de la cabeza de `develop` (`V304`), lo que impediría migrar sin `outOfOrder` sobre una base al día con `develop`. Todas las 21 migraciones propias se renumeraron de forma contigua a `V305`–`V325`, preservando intactas las migraciones de `develop` hasta `V304`:

| Anterior | Nueva | Archivo |
|---|---|---|
| V283 | V305 | `neutralize_default_evaluator_skills.sql` |
| V284 | V306 | `drop_overlays_and_institutional_adoption.sql` |
| V285 | V307 | `drop_calibration_stability_groups.sql` |
| V287 | V308 | `golden_case_score_sources_and_draft_idempotency.sql` |
| V303 | V309 | `single_skill_system.sql` |
| V304 | V310 | `calibration_score_corrections.sql` |
| V305 | V311 | `golden_case_rehearsal_scores.sql` |
| V306 | V312 | `calibration_copilot_function.sql` |
| V307 | V313 | `calibration_copilot_sessions.sql` |
| V308 | V314 | `challenge_subcalibration_runs_by_draft.sql` |
| V309 | V315 | `retire_challenge_overlay_mechanism.sql` |
| V310 | V316 | `evaluation_doubts.sql` |
| V311 | V317 | `evaluation_team_functions.sql` |
| V313 | V318 | `evaluation_doubts_team.sql` |
| V314 | V319 | `teacher_evaluator_rules.sql` |
| V315 | V320 | `resolved_verification_candidates.sql` |
| V316 | V321 | `calibration_drift_state.sql` |
| V317 | V322 | `calibration_effect_baselines.sql` |
| V318 | V323 | `golden_case_rehearsal_team.sql` |
| V319 | V324 | `retire_dead_tables_and_columns.sql` |
| V320 | V325 | `evaluator_base_guide.sql` |

## Cuarta integración con `develop` (2026-11-21, `origin/develop` `0d7a186c4`)

Develop sumó V305 (`notebook_links_and_notes_limit`) y V306 (`notebook_monthly_reset_day_up_to_31`) y publicó la OpenAPI 4.118.0. Conflictos: tres IT de migraciones, el contrato OpenAPI y el índice del registro.

- **Migraciones:** las 21 nuestras se corren dos lugares, de V305–V325 a V307–V327, en el mismo orden y sin cambiar una línea de SQL. Las de develop no cambian. Los mensajes `RAISE EXCEPTION` de las migraciones conservan el número con que se escribieron (no se tocó el SQL).
- **Tests con versiones fijadas:** cabeza 325 → 327, listas de versiones aplicadas con 326 y 327, `migrationsExecuted` 84 → 86, y los IT que migran hasta una versión intermedia (`V103MigrationIT`, `V315MigrationIT`, `V324MigrationIT`) apuntan al número nuevo de la misma migración.
- **OpenAPI:** sube a 4.123.0 con su entrada de cambios; la 4.118.0 de develop entra en el bloque «Entradas de la línea de develop».
