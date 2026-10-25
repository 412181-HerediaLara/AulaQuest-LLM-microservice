# Retiro total del backend de “Gobierno de la calibración”

Fecha: 2026-10-25. Épica «#345 · G03 Evaluador». Rama:
`feature/retiro-gobierno-calibracion` (desde `origin/develop`).

## Decisión anterior

El Backoffice tenía una vista `/admin/llm/golden-set/governance` con tres pestañas: **Auditoría**,
**Verificación periódica** y **Límites**. Se sostenía sobre cuatro operaciones administrativas
(`GET /admin/audit-events`, `GET`/`PUT /admin/calibration-verification-policy`,
`PUT /admin/calibration-limits`), el motor `VerificationPolicyService` (con `VerificationPolicy` y el
scheduling `scheduleDuePolicies`) y la escritura de versiones de límites institucionales.

## Motivo

El frontend eliminó la vista, la ruta, el slice `20-calibration-governance` y sus traducciones. Sin
consumidor, el backend quedaba exponiendo superficie administrativa sin pantalla que la use. Además,
la pestaña de verificación periódica era la única forma de configurar el motor que generaba
verificaciones automáticas: al retirarla, el scheduling se vuelve inalcanzable.

## Regla vigente

1. Se retiran las cuatro operaciones administrativas y la edición de límites institucionales desde la
   API. `CalibrationBudgetService.savePolicy` y `CalibrationLimitPolicyPort.saveVersion` dejan de
   existir; la **lectura** de límites (`findEffective`) se conserva porque alimenta el presupuesto de
   calibración y el `GET` de límites del curso.
2. Se retira `VerificationPolicyService`, el dominio `VerificationPolicy`, el scheduling
   `scheduleDuePolicies` y la rama de política del `CalibrationVerificationWorker`. El reintento de una
   verificación `FAILED_OPERATIONAL` usa un intervalo fijo (`DEFAULT_RETRY`).
3. No se generan ventanas `SCHEDULED` nuevas. Las históricas siguen siendo legibles y procesables:
   `CalibrationVerification.Origin.SCHEDULED` y las tablas de ventanas, resultados y auditoría no se
   tocan.
4. La **verificación manual** (`POST /courses/{courseId}/calibration-verifications`), su consulta, la
   reactivación histórica y los **drafts admin** siguen vigentes. `AdminCalibrationAuditController`
   pasa a `AdminCalibrationDraftController` y conserva solo `/admin/calibration-drafts` y
   `.../{draftId}`.
5. Se retira la auditoría admin global (`CalibrationAuditPort.findAll` y `AuditRepository.findAll`).
   La auditoría **por curso** (`findByCourse`) se conserva, igual que `append`.
6. `RequestContext` deja de vivir en `VerificationPolicyService` y pasa a
   `application/model/RequestContext`. `VerificationRepository.auditPolicy`, `PolicyAudit`,
   `PolicyAction` y `AuditContext` se conservan: la verificación manual escribe
   `MANUAL_REQUESTED`.
7. Se eliminan los códigos huérfanos `VERIFICATION_DISABLE_REASON_REQUIRED`,
   `CALIBRATION_POLICY_VERSION_CONFLICT` y `LLM_CALIBRATION_POLICY_START_INVALID`.
   `VERIFICATION_NOT_FOUND` se conserva.
8. **Sin DDL.** La tabla `llm.verification_policies` y sus filas quedan inertes. Dropearla es una
   decisión separada que requiere confirmación explícita y actualizar `V77MigrationIT`.

OpenAPI pasa a **4.26.0** con un cambio **no aditivo** documentado. El workbench interno pierde las
pestañas Policy y Audit y conserva Institutional, Drafts, Gateway y Budget.

## Riesgo de despliegue

El retiro de endpoints es breaking. Si producción todavía corre el frontend viejo, la vista de
gobierno fallará con `404`. El orden correcto es **frontend primero**.

## Documentos corregidos

- `docs/contracts/llm-service.openapi.yaml` (4.26.0, rutas y esquemas retirados).
- `docs/07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/clasificacion-endpoints-m2m.md`.
- `docs/contracts/equipos/creditos-estudiantes.md`.
- `docs/03-capacidades-de-ia/golden-set-y-calibracion/plan-skills-calibracion.md` (D-93, D-94 y D-108 superadas).
- `docs/03-capacidades-de-ia/golden-set-y-calibracion/08-maquina-de-estados-corridas-y-activaciones.md`.
- `docs/06-operacion-calidad-y-pruebas/06-evaluacion-diferida-verificacion-y-degradacion.md`.
- `docs/instructivo-workbench/06-modelos-shadow-glosario-y-flujo.md`.

## Evidencia

- Tests unitarios y de controller: `AdminCalibrationDraftControllerTest`,
  `CalibrationVerificationControllerTest`, `CalibrationVerificationDtosTest`,
  `CalibrationBudgetServiceTest`, `CalibrationVerificationWorkerTest`,
  `CalibrationVerificationAuthorizationTest`, `HumanFacadesAuthorizationMatrixTest`,
  `LlmErrorCodeTest`, `ApiExceptionHandlerCalibrationTokenTypeTest`.
- ITs: `CalibrationVerificationFlowIT`, `JdbcVerificationRepositoryIT`,
  `VerificationRepositoryDetailsIT`, `CalibrationDraftRepositoryIT`,
  `CalibrationAuditRepositoryIT`, `CalibrationRepositoryCodedFailuresTest`,
  `AllEndpointsRequireIdentityIT`.
- El gate de `AGENTS.md` §6.D se ejecuta en el PR.
