package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSafetyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.HistoricalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reactivación de una corrida histórica (D-103, D-140, D-141).
 * Exige actor autorizado, estado PASSED (no descartada, no fallida),
 * resuelve el deployment evaluador activo vía EvaluatorDeploymentPort bajo lock,
 * compara deployment/configuración/fingerprint contra el histórico,
 * consulta SkillSafetyPort: si la skill está insegura o el deployment no es vigente,
 * rechaza con RFC 7807 REACTIVATION_PRECONDITION_FAILED (422) o
 * HISTORICAL_CALIBRATION_NOT_REACTIVATABLE (409) según corresponda,
 * SIN mutar el historial ni el active pointer si rechaza.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class HistoricalCalibrationActivationService {

  /** Registrador de eventos de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(HistoricalCalibrationActivationService.class);

  /** Código de error RFC 7807 para precondiciones fallidas en reactivación. */
  private static final String ERR_PRECONDITION_FAILED = "REACTIVATION_PRECONDITION_FAILED";

  /** Código de error RFC 7807 cuando la corrida histórica no es reactivable. */
  private static final String ERR_NOT_REACTIVATABLE = "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE";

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


  /**
   * @param historicalCalibrationPortParam puerto de consulta histórica y estado activo
   * @param calibrationWorkflowServiceParam servicio de workflow de calibración
   * @param evaluatorDeploymentPortParam puerto del deployment evaluador
   * @param deploymentVerificationPortParam puerto de verificación observada de deployment
   * @param skillSafetyPortParam puerto de seguridad de skills
   * @param skillSnapshotPortParam puerto de snapshots de skills
   */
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

  /**
   * Reactiva una corrida histórica aprobada para un curso/cohorte.
   *
   * @param courseId id del curso/cohorte
   * @param runId id de la corrida histórica
   * @param reason motivo no vacío de la reactivación
   * @param actor identidad del docente/actor autorizado
   * @param requestContext requestId/traceparent propagados a la auditoría
   * @return ActiveCalibration resultante si fue exitosa
   * @throws IllegalArgumentException con REACTIVATION_PRECONDITION_FAILED (422) si deployment/skills fallan
   * @throws IllegalStateException con HISTORICAL_CALIBRATION_NOT_REACTIVATABLE (409) si corrida no es PASSED
   */
  @Transactional
  public ActiveCalibration reactivateHistoricalCalibration(
      UUID courseId,
      UUID runId,
      String reason,
      CallerIdentity actor,
      VerificationPolicyService.RequestContext requestContext) {

    if (reason == null || reason.isBlank()) {
      throw new IllegalArgumentException("MANUAL_VERIFICATION_REASON_REQUIRED");
    }

    if (actor == null || actor.delegatedUserId() == null) {
      throw new IllegalStateException(ERR_NOT_REACTIVATABLE);
    }

    HistoricalCalibrationPort.HistoricalRun historicalRun = historicalCalibrationPort.findHistoricalRun(courseId, runId)
          .orElseThrow(() -> new IllegalStateException(ERR_NOT_REACTIVATABLE));

      if (!"PASSED".equalsIgnoreCase(historicalRun.state())) {
        throw new IllegalStateException(ERR_NOT_REACTIVATABLE);
      }

      ModelDeploymentSummary activeEvaluator = evaluatorDeploymentPort.resolveActiveEvaluator()
          .orElseThrow(() -> new IllegalArgumentException(ERR_PRECONDITION_FAILED));

      validateDeploymentMatch(historicalRun, activeEvaluator);
      validateSkillSafety(runId);

      CallerIdentity correlatedActor = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(),
          requestContext.requestId(), requestContext.traceparent());
      calibrationWorkflowService.activate(courseId, runId, correlatedActor);

    return historicalCalibrationPort.activeCalibration(courseId)
        .orElseThrow(() -> new IllegalStateException("CALIBRATION_ACTIVATION_CONFLICT"));
  }

  private void validateDeploymentMatch(
      HistoricalCalibrationPort.HistoricalRun historicalRun,
      ModelDeploymentSummary activeEvaluator) {

    if (historicalRun.modelDeploymentId() == null
        || !historicalRun.modelDeploymentId().equals(activeEvaluator.id())) {
      LOG.warn("Reactivación rechazada: deployment histórico {} != activo {}",
          historicalRun.modelDeploymentId(), activeEvaluator.id());
      throw new IllegalArgumentException(ERR_PRECONDITION_FAILED);
    }

    Optional<ModelDeploymentSummary> historicalDeploymentSummary =
        evaluatorDeploymentPort.resolveDeployment(historicalRun.modelDeploymentId());
    if (historicalDeploymentSummary.isPresent()) {
      ModelDeploymentSummary dep = historicalDeploymentSummary.get();
      boolean mismatch = !Objects.equals(dep.provider(), activeEvaluator.provider())
          || !Objects.equals(dep.modelId(), activeEvaluator.modelId())
          || !Objects.equals(dep.modelVersion(), activeEvaluator.modelVersion());
      if (mismatch) {
        throw new IllegalArgumentException(ERR_PRECONDITION_FAILED);
      }
    }

    Optional<DeploymentVerificationPort.ObservedDeployment> observed =
        deploymentVerificationPort.observe(activeEvaluator.id());
    if (observed.isEmpty() || historicalRun.providerFingerprint() == null
        || observed.get().providerFingerprint() == null) {
      throw new IllegalArgumentException(ERR_PRECONDITION_FAILED);
    }
    if (!Objects.equals(historicalRun.providerFingerprint(), observed.get().providerFingerprint())) {
      throw new IllegalArgumentException(ERR_PRECONDITION_FAILED);
    }
  }

  private void validateSkillSafety(UUID runId) {
    List<SkillSnapshot> skillSnapshots = skillSnapshotPort.findSnapshots(runId);
    for (SkillSnapshot snapshot : skillSnapshots) {
      if (!skillSafetyPort.isSkillSafe(snapshot.skillVersionId())) {
        LOG.warn("Reactivación rechazada: skill {} ({}) no es segura",
            snapshot.skillKey(), snapshot.skillVersionId());
        throw new IllegalArgumentException(ERR_PRECONDITION_FAILED);
      }
    }
  }
}
