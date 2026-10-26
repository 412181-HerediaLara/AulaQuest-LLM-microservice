# PR #274 — registro de remediación de la revisión (workers A/B/C/D)

Fecha: 2026-10-22. PR: `2026-P4-BE/tpi-llm#274` (`feature/authoring-llm`, base `develop`).
Comentario de revisión: issue comment `6352871705`.
HEAD auditado: `f15103718425d76eafc0f33683f488598631c278` (sin cambios de HEAD; `origin/develop`
`81dedd07625546aec247220a3a5b33a34b3bf9c1` verificado contra el remoto).
Alcance: documentar los hallazgos verificados, los cambios integrados de los workers A/B/C/D, la
evidencia focalizada, las decisiones aprobadas y lo que queda pendiente. El checkpoint incluye el
`./mvnw verify` final verde sobre el candidato auditado y la primera auditoría independiente, que
dictaminó **NOT APPROVED** por tres defectos de contrato (F1/F2/F3). Esos defectos están en
remediación por los workers D/A; el siguiente candidato debe repetir el `verify` completo y una
auditoría independiente nueva. Este registro no afirma que ese próximo candidato vaya a pasar.

## 1. Archivos modificados (acumulado A/B/C/D)

Worker A — cobertura (sólo tests, sin producción):

- `app/src/test/java/.../application/service/authoring/AuthoringRequestServiceTest.java`
- `app/src/test/java/.../adapter/in/web/AuthoringRequestControllerTest.java`
- `app/src/test/java/.../application/service/authoring/PracticalChangeSetJobRunnerTest.java`
- `app/src/test/java/.../application/service/authoring/ChangeSetJsonReaderTest.java`
- `app/src/test/java/.../it/AuthoringWorkflowIT.java`

Worker B — validaciones del request:

- `app/src/main/java/.../application/service/authoring/AuthoringRequestValidator.java`
  - `Idempotency-Key` y `base_revision` limitados a 200 caracteres; snapshot limitado a 100
    archivos y 262144 bytes UTF-8 sumando `content`; comentario de `safePath` corregido.
- `app/src/test/java/.../application/service/authoring/AuthoringRequestValidatorTest.java` (nuevo).

Worker C — configuración, worker y store:

- `app/src/main/java/.../adapter/in/web/security/AuthoringGatewayAuthorization.java`
  - La lista configurada reemplaza el default; el default sigue siendo `practical-challenge-service`.
- `app/src/test/java/.../adapter/in/web/security/AuthoringGatewayAuthorizationTest.java`
- `app/src/main/java/.../adapter/out/persistence/JdbcAuthoringRequestStore.java`
  - Eliminado el UPDATE masivo por ciclo; cohortes saturadas omitidas sin consumir intento; cohortes
    con advisory lock ocupado excluidas del reintento. Locking, fencing, lease e idempotencia intactos.
- `app/src/test/java/.../it/AuthoringRequestStoreIT.java`
- `AuthoringRequestWorker.java` no requirió cambios.

Worker D — contrato, allowlist por curso y correcciones bajas:

- `app/src/main/java/.../application/service/CourseModelAssignmentService.java`
  - `AUTHORING` se suma a `COURSE_FUNCTIONS`; javadoc actualizado.
- `app/src/test/java/.../application/service/CourseModelAssignmentServiceTest.java`
- `app/src/main/java/.../adapter/in/web/ApiExceptionHandler.java`
  - Imports + nombres simples en los cuatro handlers nuevos de authoring.
- `app/src/main/java/.../application/service/authoring/AuthoringChangeSetProducer.java`
  - `import java.time.Duration;` en vez de FQN inline.
- `app/src/main/java/.../application/service/authoring/ChangeSetJsonReader.java`
  - Mensaje a `"Could not serialize the ChangeSet"`.
- `docs/contracts/llm-service.openapi.yaml`
  - Enums de función por curso (`PUT`, `DELETE` y `CourseAiSetupInput.functions`) suman `authoring`;
    `base_revision` con `maxLength: 200`; snapshot con `maxItems: 100` y 262144 bytes UTF-8; `400`
    documentado.
- `docs/contracts/authoring-changeset-v1.md`
- `docs/contracts/equipos/llm-service-contrato-authoring-practicos.md`
- `docs/03-capacidades-de-ia/10-copiloto-authoring-operacion.md`
- `docs/registro/2026-10-22-pr274-review-remediation.md` (este archivo).

No se modificó `CourseModelAssignmentController.java` ni `CourseControllersTest.java` ni
`ModelAssignmentControllerCoverageTest.java`: no fue necesario. El controlador ya aceptaba `authoring`
porque `parse` usa `ModelFunction.courseAssignable()`, y el bloqueo real estaba en el service.

Lote posterior a la auditoría (en curso, no incluido en el candidato auditado): D/A están remediando
F1 (enums de respuesta y descripciones del OpenAPI), F2 (headers de correlación y `400` en los dos
`GET` de authoring) y F3 (descripción del `POST` con el servicio confiable configurable), junto con
las pruebas de contrato/IT correspondientes. Este registro no da por cerrado ese lote.

## 2. Evidencia ejecutada (focalizada, por worker)

- Worker A: suite unitaria de authoring (15 clases) BUILD SUCCESS, 0 fallos/errores; `AuthoringWorkflowIT`
  4/4; checkstyle y PMD exit 0. Cobertura focalizada: `AuthoringRequestService` 100% instrucciones,
  `AuthoringRequestController` 100%, `PracticalChangeSetJobRunner` 94.3%, `ChangeSetJsonReader` 95.9%,
  paquete `application.service.authoring` 91.78%, `domain.authoring` 99.80%.
- Worker B: `AuthoringRequestValidatorTest` RED antes del fix (3 errores) y GREEN 9/9; regresión
  focalizada de cinco clases 32/32, 0 fallos/errores; checkstyle exit 0.
- Worker C: `AuthoringGatewayAuthorizationTest` 3/3; `AuthoringRequestStoreIT` 9/9 con PostgreSQL
  (Testcontainers), incluidos los casos RED/GREEN de saturación y lock ocupado; `AuthoringWorkflowIT`
  3/3 como regresión; checkstyle, PMD y `git diff --check` exit 0.
- Worker D: RED 14 tests (2 fallos + 2 errores) y GREEN 34/34 con
  `CourseModelAssignmentServiceTest,CourseControllersTest,ModelAssignmentControllerCoverageTest`;
  checkstyle 0 violaciones; OpenAPI parsea; `git diff --check` OK.
- Verificación final sobre el candidato integrado (workspace ancla, HEAD `f1510371...`):
  - `/tmp/pr274-final-verify-1.log`: BUILD FAILURE; el único bloqueo fueron **dos** hallazgos PMD en
    `AuthoringRequestValidator` (`CognitiveComplexity` en `validateSnapshot`, línea 100; `CommentSize`
    en la línea 135). El resto del reactor pasó y `llm-service` llegó hasta PMD.
  - `/tmp/pr274-validator-pmd-fix.md`: corrección que preserva comportamiento (extracción de
    `validateFile` y comentario de `safePath` acortado), con foco 25/25 verde; no tocó reglas ni
    supresiones de calidad.
  - `/tmp/pr274-final-verify-2.log`: **BUILD SUCCESS**, los 10 módulos del reactor `SUCCESS`, tiempo
    total 18m46. Fase unitaria: 7.798 tests, 0 fallos, 0 errores, 15 omitidos. Fase de integración:
    1.583 tests, 0 fallos, 0 errores, 31 omitidos.
  - `/tmp/pr274-final-jacoco-2.log`: **BUILD SUCCESS**, todas las comprobaciones JaCoCo cumplidas.
    Cobertura de `llm-service`: **96,024833%** de instrucciones (214.531/223.412) y **95,864926%** de
    líneas (40.965/42.732).
  Este registro refresca documentación sobre esos artefactos; no re-ejecutó Maven.

## 3. Hallazgos verificados y estado

### 3.1 AUTHORING por curso: RESUELTO en servicio; contrato de respuesta ABIERTO (F1)
Antes había una inconsistencia triple: `V178:11-16` habilitaba `authoring` en el constraint por curso,
`ModelFunction.courseAssignable()` devuelve `true`, pero `CourseModelAssignmentService.COURSE_FUNCTIONS`
no lo incluía y el enum OpenAPI de las rutas por curso tampoco.
- Fix integrado: `COURSE_FUNCTIONS` ahora incluye `AUTHORING` (sin respaldos, estado `ACTIVE`, key de
  plataforma, modelo `chat` del mismo curso). `ModelInvocationService` ya leía
  `course_function_model_config` por función, así que la asignación por curso es alcanzable por API y
  la resolución runtime coincide.
- Contrato: los tres enums de función por curso del OpenAPI incluyen `authoring`.
- El cuerpo del PR decía que `AUTHORING` "ya estaba en develop": es **incorrecto**; lo agrega este PR
  (verificado contra `develop` remoto).
- **F1 (Medium, abierto)**: los enums de respuesta del OpenAPI todavía no incluyen `AUTHORING`:
  `ProviderCredentialUsage.function` (línea 5484) y `CourseModelAssignment.function` (línea 5560),
  con descripciones obsoletas de "cinco/cuatro funciones" (líneas 980/983). Un cliente que valide el
  esquema rechaza respuestas exitosas de `PUT/GET` de asignación por curso y `usage[].function`.
  D/A lo están remediando; no estaba corregido en el candidato auditado.

### 3.2 FQN e idioma mezclado: RESUELTO
Handlers nuevos de `ApiExceptionHandler` usan imports y nombres simples; `AuthoringChangeSetProducer`
usa `java.time.Duration` importado; `ChangeSetJsonReader` usa inglés.

### 3.3 Tamaño de snapshot: RESUELTO (B implementó; D documentó)
- Decisión: **máximo 100 archivos y 262144 bytes UTF-8 sumando el `content` de todos**; el exceso
  responde **400 `validation_error`**.
- `AuthoringRequestValidator` valida ambos topes con tests RED/GREEN; OpenAPI y los documentos de
  authoring los declaran. No se editó `V178`.

### 3.4 Retención: recomendación documentada, NO aplicada
- Recomendación: tarea de limpieza de seguimiento que borre `snapshot`, `instruction` y el ChangeSet
  generado **7 días después** del estado terminal. Se documentan fecha/estado de corte y auditoría.
- En LLM sigue **sin implementar**: `EXPIRED` está dormido y no hay job de borrado ni DDL. Se registra
  la verdad: **la retención todavía no se ejecuta**; es un seguimiento documentado, no una purga activa.

### 3.5 Longitud `base_revision` / `Idempotency-Key`: RESUELTO
- `Idempotency-Key` y `base_revision` están acotados a 200 caracteres en el validador y en el contrato
  (columnas `VARCHAR(200)` de V178). No se editó `V178`.

### 3.6 Servicio confiable configurable: RESUELTO en runtime/contrato de equipo; descripción OpenAPI ABIERTA (F3)
`llm.authoring.trusted-service` reemplaza el default: el default sigue siendo
`practical-challenge-service`, pero un valor explícito puede restringir o ampliar la lista. El
contrato de equipo ya no afirma que Practical esté siempre presente.
- **F3 (Low, abierto)**: la descripción del `POST` de authoring en el OpenAPI (línea 4191) sigue
  diciendo sólo `X-Service-Id: practical-challenge-service`; debe referenciar la lista configurable
  con Practical como default. Es sólo documentación; D/A lo están remediando.

### 3.7 Saturación y lock de cohorte: RESUELTO (C)
- Se eliminó `deferOverCapacity`, que hacía un UPDATE masivo por ciclo. La admisión sigue serializada
  por advisory lock transaccional y recontada dentro de la transacción; las cohortes saturadas se
  omiten sin consumir intento y sin mutar masivamente `next_attempt_at`.
- Si el advisory lock de una cohorte está ocupado, esa cohorte se excluye en la invocación y el claim
  puede tomar otro pedido, sin reelegir la misma fila `GENERATING` con lease vencido.
- Locking, fencing por intento, lease e idempotencia se preservaron; los IT de store y workflow quedaron
  verdes.

### 3.8 Hallazgos bajos: RESUELTOS
- `safePath`: comentario corregido por B; el path sigue siendo entrada no confiable y sólo se refleja
  dentro de violations con escape JSON.
- Los dos defectos de `claimNext`/`deferOverCapacity` quedaron resueltos según 3.7.

### 3.9 `max-retries`
Se conserva el nombre `max-retries` por compatibilidad hacia atrás; su valor sigue significando
**intentos totales** (incluido el inicial), no reintentos adicionales. Documentado en la operación.

### 3.10 Auditoría independiente #1: NOT APPROVED (F1/F2/F3)
`/tmp/pr274-independent-audit-1.md` auditó el candidato en HEAD `f1510371...` y dictaminó **NOT
APPROVED as-is**: la evidencia runtime/seguridad/concurrencia/tests es sólida y los remedios
principales están implementados, pero quedan tres defectos de contrato. No re-ejecutó `verify`; leyó
los logs finales.
- **F1 (Medium)**: enums de respuesta sin `AUTHORING` (§3.1).
- **F2 (Medium)**: los dos `GET` de authoring (`getPracticalChangeSetRequest` y
  `getPracticalChangeSet`, líneas 4268-4272 y 4305-4309) no declaran `X-Request-Id` ni `traceparent`
  requeridos, ni respuesta `400`, aunque `requireCorrelation` los exige y el test ya cubre el `GET` de
  estado. Un cliente generado desde el contrato recibe `400` no documentado. D/A lo están remediando
  (headers, `400` y aserción MockMvc para el `GET` del ChangeSet).
- **F3 (Low)**: descripción del `POST` desactualizada (§3.6).

Los workers D/A están aplicando este lote de contrato/tests. El siguiente candidato debe repetir el
`verify` completo y una auditoría independiente nueva; este registro no anticipa su resultado.

## 4. Cobertura: evidencia focalizada y gate final verde

Worker A midió cobertura focalizada sobre las clases de authoring: `AuthoringRequestService` 100%,
`AuthoringRequestController` 100%, `PracticalChangeSetJobRunner` 94.3%, `ChangeSetJsonReader` 95.9%,
paquete `application.service.authoring` 91.78%, `domain.authoring` 99.80% de instrucciones. Son
números unitarios/focalizados.

El candidato integrado se re-ejecutó en el `verify` final: `jacoco:check` pasó y la cobertura
combinada de `llm-service` quedó en **96,024833%** de instrucciones y **95,864926%** de líneas
(§2), por encima del umbral único del 90%. El 92.092%/92.375% del cuerpo del PR es un número previo
al candidato y queda superseded por este reporte. El gate aplica al candidato auditado; el próximo
candidato debe repetir `verify`.

## 5. Aprobaciones (registradas)

Aprobado explícitamente por Kron (2026-10-22, relayado por coordinación):

1. **DDL / V178**: retener los tres `DROP`/`ADD` de constraints. **No editar V178** (ya correcta).
2. **OpenAPI**: cambio de contrato aprobado. Conformidad de contrato compartido con
   `2026-P4-BE/tpi-practical-challenge#257` (aprobado por `421457-LeonardoMoscovich` el
   2026-10-22T22:32:31Z, mergeado 22:33:51Z, commit `d38f74d5c33c3941f7aa0d0e74e74a9ca6281b2e`).
3. **AUTHORING por curso**: aprobado; implementado por D.
4. **Tamaño de snapshot**: decidido (100 archivos / 262144 bytes, exceso 400); implementado por B.
5. **Retención**: recomendación (7 días) documentada como tarea de seguimiento; **no aplicada**.

El PR274 sigue **draft** con `reviewDecision=REVIEW_REQUIRED`; las aprobaciones anteriores son de
alcance/contrato y no equivalen a aprobación de merge. El `verify` verde del candidato auditado no
cambia ese estado ni el veredicto **NOT APPROVED** de la auditoría por F1/F2/F3.

## 6. Solapamiento con PRs abiertos y orden de merge (propuesta, sin coordinación externa)

Archivos compartidos:
- 274 ∩ 276: `app/src/main/resources/application.yml`,
  `app/src/test/java/.../it/AllEndpointsRequireIdentityIT.java`,
  `app/src/test/java/.../it/GatewayEconomicUpgradeIT.java`,
  `docs/contracts/llm-service.openapi.yaml`.
- 274 ∩ 278: `app/src/main/java/.../application/service/ModelInvocationService.java`,
  `app/src/main/resources/application.yml`, `docs/contracts/llm-service.openapi.yaml`.
- PR276 y PR278 están OPEN, no draft, `MERGEABLE`, base `develop`.

**Propuesta de orden:** integrar primero las PR no-draft 278 y 276 sobre `develop`, luego rebasear
274 sobre ese `develop` y resolver los tres archivos compartidos, repitiendo tests focalizados y el
`verify` final. Motivo: 274 sigue draft y es la que más depende de los cambios de gateway/economía.
**No se realizó coordinación real** con los autores de 276/278 (no hay mensajería externa autorizada);
esto es sólo una propuesta para el coordinador. No se ejecutó ningún rebase.

## 7. Límites de este registro

- No hubo commit, push, rebase, checkout, ni cambio de rama; no se editó SQL/V178, configuración,
  reglas de calidad, dependencias, `AGENTS.md`/`CLAUDE.md`, tests ni el PR. Este pase es sólo
  documentación (`git diff --check`), sin Maven.
- El `verify` final y JaCoCo se ejecutaron sobre el candidato A/B/C/D en el workspace ancla; sus logs
  son la evidencia citada en §2. No cambiaron código ni tests desde la aceptación de A/B/C/D.
- La auditoría independiente #1 resultó **NOT APPROVED** por F1/F2/F3. D/A están remediando ese lote.
  El siguiente candidato debe repetir `./mvnw verify` completo y una auditoría independiente nueva;
  no se afirma que vaya a pasar.
