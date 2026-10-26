package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RequestContext;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSafetyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.HistoricalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reactivación de una corrida histórica (D-103, D-140, D-141).
 * Exige actor autorizado y estado PASSED, resuelve el deployment
 * evaluador activo y verifica fingerprint y seguridad de skills,
 * sin mutar el historial si rechaza.
 */
@Service
public class HistoricalCalibrationActivationService {

  /** Registrador de eventos de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(HistoricalCalibrationActivationService.class);

  /** Repositorio de corridas de calibración. */
  private final HistoricalCalibrationPort historicalCalibrationPort;
  /** Servicio para gestionar el ciclo de vida del flujo de calibración. */
  private final CalibrationWorkflowService calibrationWorkflowService;
  /** Puerto de resolución de despliegue evaluador y restricción de fallback. */
  private final EvaluatorDeploymentPort evaluatorDeploymentPort;
  /** Puerto de observación de despliegues y fingerprints en runtime. */
  private final DeploymentVerificationPort deploymentVerificationPort;
  /** Puerto de verificación de seguridad y habilitación de skills. */
  private final SkillSafetyPort skillSafetyPort;
  /** Repositorio de skills versionadas y snapshots de corridas. */
  private final SkillSnapshotPort skillSnapshotPort;


  /** @param historicalCalibrationPortParam puerto histórico
   * @param calibrationWorkflowServiceParam workflow de calibración
   * @param evaluatorDeploymentPortParam deployment evaluador
   * @param deploymentVerificationPortParam verificación observada
   * @param skillSafetyPortParam seguridad de skills
   * @param skillSnapshotPortParam snapshots de skills */
  public HistoricalCalibrationActivationService(
      HistoricalCalibrationPort historicalCalibrationPortParam,
      CalibrationWorkflowService calibrationWorkflowServiceParam,
      EvaluatorDeploymentPort evaluatorDeploymentPortParam,
      DeploymentVerificationPort deploymentVerificationPortParam,
      SkillSafetyPort skillSafetyPortParam,
      SkillSnapshotPort skillSnapshotPortParam) {
    this.historicalCalibrationPort = Objects.requireNonNull(
        historicalCalibrationPortParam, "historicalCalibrationPort is required");
    this.calibrationWorkflowService = Objects.requireNonNull(
        calibrationWorkflowServiceParam, "calibrationWorkflowService is required");
    this.evaluatorDeploymentPort = Objects.requireNonNull(
        evaluatorDeploymentPortParam, "evaluatorDeploymentPort is required");
    this.deploymentVerificationPort = Objects.requireNonNull(
        deploymentVerificationPortParam, "deploymentVerificationPort is required");
    this.skillSafetyPort = Objects.requireNonNull(
        skillSafetyPortParam, "skillSafetyPort is required");
    this.skillSnapshotPort = Objects.requireNonNull(
        skillSnapshotPortParam, "skillSnapshotPort is required");
  }

  /** @param courseId id del curso/cohorte
   * @param runId id de la corrida histórica
   * @param reason motivo no vacío de la reactivación
   * @param actor identidad del docente autorizado
   * @param requestContext requestId/traceparent de auditoría
   * @return calibración activa resultante */
  @Transactional
  public ActiveCalibration reactivateHistoricalCalibration(
      UUID courseId,
      UUID runId,
      String reason,
      CallerIdentity actor,
      RequestContext requestContext) {

    if (reason == null || reason.isBlank()) {
      throw failure(CatalogCodes.MANUAL_VERIFICATION_REASON_REQUIRED, courseId, runId);
    }

    if (actor == null || actor.delegatedUserId() == null) {
      throw notReactivatable(courseId, runId);
    }

    HistoricalCalibrationPort.HistoricalRun historicalRun = historicalCalibrationPort.findHistoricalRun(courseId, runId)
          .orElseThrow(() -> notReactivatable(courseId, runId));

      if (!"PASSED".equalsIgnoreCase(historicalRun.state())) {
        throw notReactivatable(courseId, runId);
      }

      ModelDeploymentSummary activeEvaluator = evaluatorDeploymentPort.resolveActiveEvaluator()
          .orElseThrow(() -> preconditionFailed(courseId, runId));

      validateDeploymentMatch(courseId, runId, historicalRun, activeEvaluator);
      validateSkillSafety(courseId, runId);

      CallerIdentity correlatedActor = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(),
          requestContext.requestId(), requestContext.traceparent());
      calibrationWorkflowService.activate(courseId, runId, correlatedActor);

    return historicalCalibrationPort.activeCalibration(courseId)
        .orElseThrow(() -> failure(CatalogCodes.CALIBRATION_ACTIVATION_CONFLICT, courseId, runId));
  }

  private void validateDeploymentMatch(
      UUID courseId,
      UUID runId,
      HistoricalCalibrationPort.HistoricalRun historicalRun,
      ModelDeploymentSummary activeEvaluator) {

    if (historicalRun.modelDeploymentId() == null
        || !historicalRun.modelDeploymentId().equals(activeEvaluator.id())) {
      LOG.warn("Reactivación rechazada: deployment histórico {} != activo {}",
          historicalRun.modelDeploymentId(), activeEvaluator.id());
      throw preconditionFailed(courseId, runId);
    }

    Optional<ModelDeploymentSummary> historicalDeploymentSummary =
        evaluatorDeploymentPort.resolveDeployment(historicalRun.modelDeploymentId());
    if (historicalDeploymentSummary.isPresent()) {
      ModelDeploymentSummary dep = historicalDeploymentSummary.get();
      boolean mismatch = !Objects.equals(dep.provider(), activeEvaluator.provider())
          || !Objects.equals(dep.modelId(), activeEvaluator.modelId())
          || !Objects.equals(dep.modelVersion(), activeEvaluator.modelVersion());
      if (mismatch) {
        throw preconditionFailed(courseId, runId);
      }
    }

    Optional<DeploymentVerificationPort.ObservedDeployment> observed =
        deploymentVerificationPort.observe(activeEvaluator.id());
    if (observed.isEmpty() || historicalRun.providerFingerprint() == null
        || observed.get().providerFingerprint() == null) {
      throw preconditionFailed(courseId, runId);
    }
    if (!Objects.equals(historicalRun.providerFingerprint(), observed.get().providerFingerprint())) {
      throw preconditionFailed(courseId, runId);
    }
  }

  private void validateSkillSafety(UUID courseId, UUID runId) {
    List<SkillSnapshot> skillSnapshots = skillSnapshotPort.findSnapshots(runId);
    for (SkillSnapshot snapshot : skillSnapshots) {
      if (!skillSafetyPort.isSkillSafe(snapshot.skillVersionId())) {
        LOG.warn("Reactivación rechazada: skill {} ({}) no es segura",
            snapshot.skillKey(), snapshot.skillVersionId());
        throw preconditionFailed(courseId, runId);
      }
    }
  }

  private static CodedException notReactivatable(UUID courseId, UUID runId) {
    return failure(CatalogCodes.HISTORICAL_CALIBRATION_NOT_REACTIVATABLE, courseId, runId);
  }

  private static CodedException preconditionFailed(UUID courseId, UUID runId) {
    return failure(CatalogCodes.REACTIVATION_PRECONDITION_FAILED, courseId, runId);
  }

  private static CodedException failure(String code, UUID courseId, UUID runId) {
    return CatalogCodes.calibrationConflict(code, Map.of("courseId", courseId, "runId", runId));
  }
}
