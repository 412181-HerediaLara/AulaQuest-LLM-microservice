# Inventario de autorización de endpoints

**Corte:** 2026-10-13 · **Alcance:** operaciones del PR #174 que cambiaron o requieren decidir entre principal humano y principal de servicio. Se compararon los guards de `origin/develop..HEAD`, el OpenAPI y las referencias de consumidores en contratos, scripts, laboratorio y `labs/angular/llm-workbench`.

## Criterio

- `Humano`: principal `gatewayUser` con rol humano requerido por el guard y, para recursos de curso, membresía/permisos de escritura comprobados en Courses.
- `Servicio delegado`: principal `gatewayService` con el scope específico y `X-Delegated-User` validado por el Gateway; el servicio comprueba la membresía del usuario delegado en Courses. No se confía en headers de usuario enviados por el cliente.
- Cuando un servicio real está documentado, la operación declara ambas alternativas OpenAPI y acepta cada una por su guard correspondiente. Cuando solo se encontró uso desde Workbench o no hay consumidor M2M documentado, la operación queda humana.

## Operaciones con consumidor M2M documentado

| Método | Ruta | Controlador / método | PR antes de este fix → develop | Consumidor comprobado y decisión |
|---|---|---|---|---|
| GET | `/courses/{courseId}/rubrics` | `RubricController.list` | Humano → servicio delegado aceptado | Tema 12, contrato de backoffice §1: lectura de rúbricas de curso. Dual. |
| POST | `/courses/{courseId}/rubrics` | `RubricController.create` | Humano → servicio delegado aceptado | Tema 12: creación de rúbricas. Dual. |
| GET | `/courses/{courseId}/rubrics/{versionId}` | `RubricController.get` | Humano → servicio delegado aceptado | Tema 12: detalle de rúbrica. Dual. |
| PATCH | `/courses/{courseId}/rubrics/{versionId}` | `RubricController.update` | Humano → servicio delegado aceptado | Tema 12: actualización de rúbricas. Dual. |
| POST | `/courses/{courseId}/rubrics/{versionId}/publish` | `RubricController.publish` | Humano → servicio delegado aceptado | Tema 12: publicación de rúbricas. Dual. |
| POST | `/courses/{courseId}/rubrics/{versionId}/next-version` | `RubricController.createNextVersion` | Humano → servicio delegado aceptado | Tema 12: versionado de rúbricas. Dual. |
| POST | `/courses/{courseId}/golden-sets/copy-from-base/{baseVersionId}` | `CourseGoldenSetController.copyFromBase` | Humano → servicio delegado aceptado | Tema 12: gestión de Golden Sets. Dual. |
| GET | `/courses/{courseId}/golden-sets` | `CourseGoldenSetController.list` | Humano → servicio delegado aceptado | Tema 12: consulta de Golden Sets. Dual. |
| POST | `/courses/{courseId}/golden-sets` | `CourseGoldenSetController.create` | Humano → servicio delegado aceptado | Tema 12: creación de Golden Sets. Dual. |
| POST | `/courses/{courseId}/golden-sets/{versionId}/cases` | `CourseGoldenSetController.addCase` | Humano → servicio delegado aceptado | Tema 12: carga de casos. Dual. |
| GET | `/courses/{courseId}/golden-sets/{versionId}` | `CourseGoldenSetController.get` | Humano → servicio delegado aceptado | Tema 12: detalle de Golden Set. Dual. |
| PATCH | `/courses/{courseId}/golden-sets/{versionId}/cases/{caseId}` | `CourseGoldenSetController.updateCase` | Humano → servicio delegado aceptado | Tema 12: edición de casos. Dual. |
| POST | `/courses/{courseId}/golden-sets/{versionId}/publish` | `CourseGoldenSetController.publish` | Humano → servicio delegado aceptado | Tema 12: publicación de Golden Sets. Dual. |
| POST | `/courses/{courseId}/golden-sets/{versionId}/next-version` | `CourseGoldenSetController.createNextVersion` | Humano → servicio delegado aceptado | Tema 12: versionado de Golden Sets. Dual. |
| DELETE | `/courses/{courseId}/golden-sets/{versionId}` | `CourseGoldenSetController.deleteUnusedDraft` | Humano → servicio delegado aceptado | Tema 12: gestión de borradores. Dual. |
| GET | `/courses/{courseId}/calibrations` | `CalibrationRunController.list` | Humano → servicio delegado aceptado | Tema 02 §2.1 y Tema 12: historial de corridas. Dual. |
| GET | `/courses/{courseId}/calibrations/stability-groups` | `CalibrationRunController.groups` | Humano → servicio delegado aceptado | Workbench usa la ruta; el backoffice puede consultar calibración bajo el scope de calibración de Tema 12. Dual. |
| POST | `/courses/{courseId}/calibrations` | `CalibrationRunController.create` | Humano → servicio delegado aceptado | Tema 12: inicio de calibración. Dual. |
| GET | `/courses/{courseId}/calibrations/{runId}` | `CalibrationRunController.get` | Humano → servicio delegado aceptado | Tema 02 §2.2 y Tema 12: detalle de corrida. Dual. |
| POST | `/courses/{courseId}/calibrations/{runId}/activate-preview` | `CalibrationActivationController.preview` | Humano → servicio delegado aceptado | Tema 12: previsualización de activación. Dual. |
| POST | `/courses/{courseId}/calibrations/{runId}/activate` | `CalibrationActivationController.activate` | Humano → servicio delegado aceptado | Tema 12: activación de calibración. Dual. |
| GET | `/courses/{courseId}/active-calibration` | `CourseEvaluationStatusController.activeCalibration` | Dual conservado en PR; `require()` en develop | Tema 02 §2.3. Dual. |
| GET | `/courses/{courseId}/challenge-calibration-assignments` | `CourseEvaluationStatusController.assignments` | Dual conservado en PR; `require()` en develop | Tema 02 §2.4. Dual. |
| GET | `/courses/{courseId}/pending-evaluations` | `CourseEvaluationStatusController.pendingEvaluations` | Dual conservado en PR; `require()` en develop | Tema 02 §2.5. Dual. |
| GET | `/courses/{courseId}/eligible-interactions` | `EligibleInteractionsController.list` | Humano en PR → servicio delegado aceptado | Tema 12 §2.1, grupo Evidencia. Dual. |
| POST | `/courses/{courseId}/eligible-interactions/{interactionId}/anonymize-preview` | `EligibleInteractionsController.preview` | Humano en PR → servicio delegado aceptado | Tema 12 §2.1, grupo Evidencia. Dual. |
| POST | `/courses/{courseId}/synthetic-golden-set-cases` | `SyntheticGoldenSetController.propose` | Humano en PR → servicio delegado aceptado | Tema 12 §2.1, grupo Evidencia. Dual. |
| POST | `/courses/{courseId}/golden-set-imports` | `GoldenSetImportController.create` | Humano en PR → servicio delegado aceptado | Tema 12 §2.1, grupo Importaciones. Dual. |
| POST | `/courses/{courseId}/golden-set-imports/{batchId}/validate` | `GoldenSetImportController.validate` | Humano en PR → servicio delegado aceptado | Tema 12 §2.1, grupo Importaciones. Dual. |
| PATCH | `/courses/{courseId}/golden-set-imports/{batchId}/rows/{rowNumber}` | `GoldenSetImportController.replace` | Humano en PR → servicio delegado aceptado | Tema 12 §2.1, grupo Importaciones. Dual. |
| POST | `/courses/{courseId}/golden-set-imports/{batchId}/commit` | `GoldenSetImportController.commit` | Humano en PR → servicio delegado aceptado | Tema 12 §2.1, grupo Importaciones. Dual. |
| GET | `/admin/rubric-templates` | `RubricTemplateController.list` | Humano → `requireTemplateManager()` en develop | Tema 12 §1: scope `llm.rubric-template.manage`. Dual, con scope dedicado. |
| GET | `/admin/rubric-templates/{id}` | `RubricTemplateController.get` | Humano → `requireTemplateManager()` en develop | Tema 12: consulta de plantillas. Dual, con scope dedicado. |
| POST | `/admin/rubric-templates` | `RubricTemplateController.create` | Humano → `requireTemplateManager()` en develop | Tema 12: creación de plantillas. Dual, con scope dedicado. |
| PATCH | `/admin/rubric-templates/{id}` | `RubricTemplateController.update` | Humano → `requireTemplateManager()` en develop | Tema 12: edición de plantillas. Dual, con scope dedicado. |
| POST | `/admin/rubric-templates/{id}/publish` | `RubricTemplateController.publish` | Humano → `requireTemplateManager()` en develop | Tema 12: publicación de plantillas. Dual, con scope dedicado. |
| POST | `/admin/rubric-templates/{id}/next-version` | `RubricTemplateController.next` | Humano → `requireTemplateManager()` en develop | Tema 12: versionado de plantillas. Dual, con scope dedicado. |
| GET | `/admin/institutional-calibration/profile` | `InstitutionalCalibrationController.profile` | Humano → `requireInstitutionalManager()` en develop | Tema 12 §1: scope `llm.institutional-calibration.manage`. Dual con política de delegación ADMIN. |
| POST | `/admin/institutional-calibration/profile` | `InstitutionalCalibrationController.configure` | Humano → `requireInstitutionalManager()` en develop | Tema 12: configuración institucional. Dual con política de delegación ADMIN. |
| GET | `/admin/institutional-calibration/runs` | `InstitutionalCalibrationController.list` | Humano → `requireInstitutionalManager()` en develop | Tema 12: listado de corridas institucionales. Dual con política de delegación ADMIN. |
| POST | `/admin/institutional-calibration/runs` | `InstitutionalCalibrationController.create` | Humano → `requireInstitutionalManager()` en develop | Tema 12: ejecución institucional. Dual con política de delegación ADMIN. |
| GET | `/admin/institutional-calibration/runs/{runId}` | `InstitutionalCalibrationController.get` | Humano → `requireInstitutionalManager()` en develop | Tema 12: detalle institucional. Dual con política de delegación ADMIN. |
| GET | `/model-assignments/{function}` | `ModelAssignmentController.get` | Dual conservado en el código; el contrato carecía de seguridad propia | Tema 12 §1: asignación de modelo. Dual, scope de asignaciones y ADMIN delegado. |
| PUT | `/model-assignments/{function}` | `ModelAssignmentController.put` | Dual conservado en el código; el contrato carecía de seguridad propia | Tema 12: escritura de asignación. Dual, scope de asignaciones y ADMIN delegado. |
| GET | `/model-assignments/{function}/candidates` | `ModelAssignmentController.candidates` | Dual conservado en el código; el contrato carecía de seguridad propia | Tema 12: consulta de candidatos. Dual, scope de asignaciones y ADMIN delegado. |
| PUT | `/model-assignments/{function}/candidates` | `ModelAssignmentController.putCandidates` | Dual conservado en el código; el contrato carecía de seguridad propia | Tema 12: escritura de candidatos. Dual, scope de asignaciones y ADMIN delegado. |
| GET / POST | `/admin/provider-credentials` | `ProviderCredentialController.list / create` | Dual conservado en el código; el contrato carecía de seguridad propia | Tema 12 §1: credenciales de proveedor. Dual con scope `llm.golden-set.manage` y ADMIN delegado. |
| DELETE | `/admin/provider-credentials/{credentialId}` | `ProviderCredentialController.delete` | Dual conservado en el código; el contrato carecía de seguridad propia | Tema 12: baja de credencial. Dual. |
| POST | `/admin/provider-credentials/{credentialId}/discover-models` | `ProviderCredentialController.discover` | Dual conservado en el código; el contrato carecía de seguridad propia | Workbench usa esta ruta; Tema 12 asigna gestión de credenciales a backoffice. Dual. |
| POST | `/admin/provider-credentials/{credentialId}/test-model` | `ProviderCredentialController.testModel` | Dual conservado en el código; el contrato carecía de seguridad propia | Workbench y Tema 12. Dual. |
| POST | `/admin/provider-credentials/{credentialId}/deployments` | `ProviderCredentialController.createDeployment` | Dual conservado en el código; el contrato carecía de seguridad propia | Tema 12 §1: despliegues. Dual. |
| GET | `/courses/{courseId}/pending-evaluations/count` | `CoursePendingEvaluationCountController` | Servicio M2M descrito por el contrato | Descripción OpenAPI: Courses consulta con `llm.evaluation.pending.read`; queda solo servicio. |
| GET | `/tutor/conversations` | `ConversationController.list` | Servicio con sujeto `learner_id` | OpenAPI y contrato EP-05: servicio de tutor; solo servicio. |
| POST | `/tutor/conversations` | `ConversationController.create` | Servicio con sujeto del alumno | OpenAPI y contrato EP-05: servicio de tutor; solo servicio. |
| GET | `/tutor/conversations/{conversationId}/messages` | `ConversationController.messages` | Rama docente + rama de servicio | La rama docente exige `isTeacher()` y validación de identidad; la rama de alumno exige `requireLearner`. Dual explícito por operación. |
| POST | `/tutor/conversations/{conversationId}/messages` | `ConversationController.appendMessage` | Servicio con sujeto del alumno | OpenAPI y contrato EP-05: servicio de tutor; solo servicio. |

## Operaciones humanas o sin consumidor M2M comprobado

Estas operaciones tenían o heredaban guards de servicio en `develop`, pero al revisar contratos, `scripts/`, `lab/` y `labs/angular/llm-workbench` no se encontró un llamador M2M real. Se conserva el guard humano del PR y OpenAPI declara `gatewayUser`.

| Método | Ruta | Controlador / método | Evidencia de uso / decisión |
|---|---|---|---|
| POST | `/courses/{courseId}/calibrations/{runId}/cancellation` | `CalibrationRunController.cancel` | Sin consumidor M2M en contratos; la cancelación es explícitamente no soportada. |
| GET | `/evaluation-presets` | `EvaluationPresetController.list` | Workbench; no contrato M2M. |
| GET | `/evaluation-presets/{id}` | `EvaluationPresetController.get` | Workbench; no contrato M2M. |
| POST | `/evaluation-presets` | `EvaluationPresetController.create` | Workbench; no contrato M2M. |
| POST | `/evaluation-presets/{id}/clone-to-course/{courseId}` | `EvaluationPresetController.cloneToCourse` | Workbench; no contrato M2M. |
| GET | `/courses/{courseId}/shadow-runs` | `ShadowRunController.list` | Workbench; no contrato M2M. |
| POST | `/courses/{courseId}/shadow-runs` | `ShadowRunController.create` | Workbench; no contrato M2M. |
| GET | `/courses/{courseId}/shadow-runs/{runId}` | `ShadowRunController.get` | Workbench; no contrato M2M. |
| GET | `/courses/{courseId}/calibration-history` | `CalibrationHistoryController.list` | Workbench; Tema 02 usa `/calibrations`, no esta ruta. |
| GET | `/courses/{courseId}/calibration-runs/{runId}` | `CalibrationHistoryController.get` | Workbench; Tema 02 usa `/calibrations/{runId}`. |
| POST | `/courses/{courseId}/calibration-runs/{runId}/cancellation` | `CalibrationHistoryController.cancel` | Sin consumidor M2M. |
| POST | `/admin/skill-incidents/{incidentId}/reprocess` | `SkillIncidentReprocessingController.reprocess` | Orquestación operativa exclusiva de principal humano con rol ADMIN; no se delega a servicios M2M. |
| GET | `/courses/{courseId}/calibration-limits` | `CalibrationHistoryController.limits` | Workbench; sin consumidor M2M documentado. |
| GET | `/courses/{courseId}/audit-events` | `CalibrationHistoryController.auditEvents` | Workbench; el backoffice consulta la auditoría admin por ruta distinta. |
| GET | `/courses/{courseId}/rubric-overlays` | `CourseRubricOverlayController.list` | Workbench; no contrato M2M. |
| GET / GET / POST / PATCH / POST / POST / GET | `/courses/{courseId}/challenges/{challengeId}/rubric-overlay[/{versionId}[/publish|/next-version|/effective]]` | `ChallengeRubricOverlayController` | Workbench y edición docente; sin consumidor M2M documentado. |
| GET | `/courses/{courseId}/golden-set-update-proposals` | `GoldenSetUpdateProposalController.list` | Workbench; sin consumidor M2M documentado. |

Las rutas nuevas del PR sin equivalente en `origin/develop` (por ejemplo `rubric-packs`, `calibration-drafts`, `challenge-calibrations` y `calibration-verifications`) se incorporan con su guard humano y seguridad `gatewayUser`; el inventario no infiere compatibilidad M2M sin consumidor de contrato.

## Contrato y prueba mecánica

El contrato ejecutable declara seguridad por operación en `docs/contracts/llm-service.openapi.yaml`. `OpenApiSecurityConsistencyTest` contrasta cada método HTTP y ruta con el cuerpo del método y sus helpers locales; no omite controladores enteros ni inspecciona imports. El test de mensajes del tutor verifica las dos ramas de autorización que implementa `ConversationController.messages`.

Fuentes de caller: [`tema-02-cursos-y-matricula.md`](equipos/tema-02-cursos-y-matricula.md) §2; [`tema-12-backoffice-admin.md`](equipos/tema-12-backoffice-admin.md) §1; operaciones de Workbench en `labs/angular/llm-workbench/src/app/features/`; referencias de tutor en `docs/contracts/llm-service.openapi.yaml` y los contratos EP-05.
