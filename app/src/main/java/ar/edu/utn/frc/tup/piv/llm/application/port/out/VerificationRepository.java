package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import java.time.Duration;
import java.util.Optional;

/** Persistencia de ventanas de verificación. */
public interface VerificationRepository {

  /** Resolves the currently active calibration and its evaluator deployment.
   * @param courseCohortId calibration owner
   * @return active calibration linkage */
  default Optional<ActiveActivation> findActiveActivation(UUID courseCohortId) {
    return Optional.empty();
  }

  /**
   * Lista las calibraciones vigentes (de curso y de desafío) que la
   * verificación diaria debe controlar.
   * @return calibraciones activas, sin repetir corrida
   */
  default List<ActiveActivationOfCourse> findActiveCalibrations() {
    return List.of();
  }

  /** Resolves the owning course only while an activation remains active.
   * @param activationId requested active calibration run
   * @return owning course, when the activation is current
   */
  default Optional<UUID> findActiveCourseForActivation(UUID activationId) {
    return Optional.empty();
  }

  /** Reads a verification and its safe result projection within its course.
   * @param courseCohortId owning cohort
   * @param verificationId requested window
   * @return window and safe result if found */
  default Optional<VerificationDetails> findVerificationDetails(UUID courseCohortId,
      UUID verificationId) {
    return Optional.empty();
  }

  /** Busca la ventana idempotente de una activación.
   * @param activationId activación evaluada
   * @param windowKey clave temporal o manual
   * @return ventana encontrada, si existe */
  Optional<CalibrationVerification> findWindow(UUID activationId, String windowKey);

  /** Busca una ventana por su identificador.
   * @param verificationId identificador de verificación
   * @return ventana encontrada, si existe */
  Optional<CalibrationVerification> findVerification(UUID verificationId);

  /** Lista las ventanas de una cohorte.
   * @param courseCohortId cohorte propietaria
   * @return ventanas asociadas a la cohorte */
  List<CalibrationVerification> findWindows(UUID courseCohortId);

  /** Persiste una ventana de verificación.
   * @param verification ventana a guardar
   * @return ventana persistida */
  CalibrationVerification saveWindow(CalibrationVerification verification);

  /** Reclama atómicamente una ventana vencida y adquiere un lease exclusivo.
   * @param owner unique worker identity
   * @param now injected current time
   * @param lease lease duration
   * @return claimed window, if one was due */
  Optional<CalibrationVerification> claimNext(String owner, Instant now, Duration lease);

  /** Persiste el estado final, resultado observado y libera el lease.
   * @param verification completed window
   * @param result observed result data
   * @param finishedAt completion time
   * @param retryAt next retry time, or null
   * @param safeErrorCode stable safe operational code */
  void complete(CalibrationVerification verification, VerificationResult result,
      Instant finishedAt, Instant retryAt, String safeErrorCode);

  /** Registra la auditoría durable de una acción de política.
   * @param audit policy audit details */
  void auditPolicy(PolicyAudit audit);

  /** Durable policy audit entry.
   * @param courseCohortId policy cohort
   * @param actorId admin actor
   * @param action policy change
   * @param context request trace context
   * @param occurredAt event time */
  record PolicyAudit(UUID courseCohortId, UUID actorId, PolicyAction action, AuditContext context,
      Instant occurredAt) { }

  /** Policy action and state transition.
   * @param code action code
   * @param previousEnabled previous state
   * @param newEnabled resulting state
   * @param reason required disable explanation */
  record PolicyAction(String code, boolean previousEnabled, boolean newEnabled, String reason) { }

  /** Request identifiers recorded with an audit action.
   * @param requestId request identifier
   * @param traceparent W3C trace context */
  record AuditContext(String requestId, String traceparent) { }

  /** Deployment metadata observed by the worker.
   * @param fingerprint provider fingerprint
   * @param provider provider key
   * @param model model identifier
   * @param modelVersion model version */
  record DeploymentSnapshot(String fingerprint, String provider, String model, String modelVersion) { }

  /** Final classification persisted for an attempt.
   * @param result terminal result
   * @param calibrationValidity resulting validity
   * @param evaluatorAvailability observed availability
   * @param safeReasonCode safe reason code */
  record ResultClassification(String result, String calibrationValidity,
      String evaluatorAvailability, String safeReasonCode) { }

  /** Result persisted for a verification attempt.
   * @param calibrationRunId calibration run, when available
   * @param deployment observed deployment
   * @param classification attempt classification
   * @param observedAt observation time */
  record VerificationResult(UUID calibrationRunId, DeploymentSnapshot deployment,
      ResultClassification classification, Instant observedAt) { }

  /** Active calibration linkage used to enqueue a manual verification.
   * @param activationId active calibration run ID
   * @param deploymentId evaluator deployment ID */
  record ActiveActivation(UUID activationId, UUID deploymentId) { }

  /** Calibración vigente a controlar por la verificación programada.
   * @param courseCohortId curso dueño de la calibración
   * @param activationId corrida de calibración vigente
   * @param deploymentId deployment del evaluador de esa corrida */
  record ActiveActivationOfCourse(UUID courseCohortId, UUID activationId, UUID deploymentId) { }

  /**
   * @param window durable verification window
   * @param attempt execution and retry state
   * @param result safe observed result
   */
  record VerificationDetails(CalibrationVerification window, VerificationAttempt attempt,
      VerificationResult result) { }

  /**
   * @param count execution attempts
   * @param nextRetryAt next retry time
   * @param startedAt first start time
   * @param finishedAt terminal time
   * @param lastErrorCode safe operational code
   */
  record VerificationAttempt(int count, Instant nextRetryAt, Instant startedAt, Instant finishedAt,
      String lastErrorCode) { }
}
