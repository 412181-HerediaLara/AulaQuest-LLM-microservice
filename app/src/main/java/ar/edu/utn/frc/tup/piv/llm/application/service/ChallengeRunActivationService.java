package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Una corrida de desafío aprobada (vía B3) rige solo a ese desafío, igual que
// una del curso rige al curso: se activa sola. Nunca toca la calibración, la
// baseline ni las skills del curso. Si el desafío ya está congelado (D-11) la
// corrida queda registrada y aprobada, pero no lo reemplaza.
/** Activa sola, para su desafío, la corrida propia que terminó aprobada. */
@Service
public class ChallengeRunActivationService {
  /** Acción de auditoría de una corrida propia que pasó a regir al desafío. */
  static final String ACTIVATED = "calibration.challenge-activated";
  /** Acción de auditoría de una corrida aprobada que no pudo regir al desafío. */
  static final String SKIPPED = "calibration.challenge-activation-skipped";
  /** Corridas propias de cada desafío y sus asignaciones. */
  private final ChallengeSubcalibrationPort subcalibrations;
  /** Quién encoló la corrida. */
  private final CalibrationRunTargetsPort runs;
  /** Registro de activaciones. */
  private final AuditRecordPort audit;

  /** @param subcalibrationsParam corridas propias y asignaciones
   * @param runsParam corridas de calibración
   * @param auditParam auditoría */
  public ChallengeRunActivationService(ChallengeSubcalibrationPort subcalibrationsParam,
      CalibrationRunTargetsPort runsParam, AuditRecordPort auditParam) {
    this.subcalibrations = subcalibrationsParam;
    this.runs = runsParam;
    this.audit = auditParam;
  }

  /** @param courseId curso de la corrida
   * @param runId corrida que terminó
   * @return true si es la corrida propia de un desafío (la maneja este servicio) */
  public boolean handles(UUID courseId, UUID runId) {
    return runs.isChallengeRun(courseId, runId) && subcalibrations.challengeOfRun(runId).isPresent();
  }

  /** Hace que la corrida aprobada rija para su desafío, salvo que esté congelado.
   * @param courseId curso de la corrida
   * @param runId corrida propia aprobada
   * @return true si quedó rigiendo al desafío; false si estaba congelado o no
   *     es una corrida de desafío */
  @Transactional
  public boolean activateApproved(UUID courseId, UUID runId) {
    UUID challengeId = subcalibrations.challengeOfRun(runId).orElse(null);
    if (challengeId == null) {
      return false;
    }
    UUID creator = runs.createdBy(courseId, runId)
        .orElseThrow(() -> new IllegalStateException("La corrida no existe en el curso"));
    var system = new CallerIdentity(CalibrationActivationService.SYSTEM_SERVICE_ID, creator,
        UUID.randomUUID().toString(), null);
    if (!subcalibrations.govern(courseId, challengeId, runId)) {
      subcalibrations.markPassed(runId);
      record(SKIPPED, runId, system, courseId, challengeId, "CHALLENGE_LOCKED");
      return false;
    }
    subcalibrations.activeSlot(courseId, challengeId, runId);
    record(ACTIVATED, runId, system, courseId, challengeId, "AUTOMATIC");
    return true;
  }

  private void record(String action, UUID runId, CallerIdentity actor, UUID courseId, UUID challengeId,
      String reason) {
    audit.record(action, "calibration-run", runId, actor, "{\"courseId\":\"" + courseId + "\",\"challengeId\":\""
        + challengeId + "\",\"reason\":\"" + reason + "\"}");
  }
}
