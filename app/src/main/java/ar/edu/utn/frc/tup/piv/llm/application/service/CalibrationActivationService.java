package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Activa una calibración y migra los desafíos confirmados por el docente a esa
 * versión. */
@Service
public class CalibrationActivationService {
  /** Marca la corrida de calibración como activa para el curso. */
  private final CalibrationWorkflowService workflow;
  /** Migra las asignaciones calibración↔desafío de los desafíos aprobados. */
  private final ChallengeCalibrationAssignmentRepository assignments;
  /** Valida y consume el token de confirmación de la migración. */
  private final CalibrationMigrationConfirmation confirmations;
  /** Registro de auditoría de la migración de desafíos. */
  private final AuditRepository audit;

  /** @param workflowParam servicio de flujo de calibración, para activar
   * @param assignmentsParam repositorio de asignaciones calibración↔desafío
   * @param confirmationsParam validador/consumidor del token de confirmación
   * @param auditParam repositorio de auditoría */
  public CalibrationActivationService(
      CalibrationWorkflowService workflowParam,
      ChallengeCalibrationAssignmentRepository assignmentsParam,
      CalibrationMigrationConfirmation confirmationsParam,
      AuditRepository auditParam) {
    this.workflow = workflowParam;
    this.assignments = assignmentsParam;
    this.confirmations = confirmationsParam;
    this.audit = auditParam;
  }

  /** Activa la calibración indicada para el curso y migra a ella los desafíos.
   * @param courseId id del curso/cohorte
   * @param runId id de la corrida de calibración a activar
   * @param actor docente que confirma la activación
   * @param confirmationToken token de confirmación emitido para esta migración
   * @param selectedChallenges desafíos que el docente eligió migrar */
  @Transactional
  public void activateAndMigrate(
      UUID courseId,
      UUID runId,
      CallerIdentity actor,
      String confirmationToken,
      Set<UUID> selectedChallenges) {
    Set<UUID> approvedChallenges =
        confirmations.consume(confirmationToken, courseId, runId, selectedChallenges);
    workflow.activate(courseId, runId, actor);
    int migrated = assignments.migrate(courseId, runId, approvedChallenges);
    audit.record(
        "calibration.challenges-migrated",
        "calibration-run",
        runId,
        actor,
        "{\"courseId\":\""
            + courseId
            + "\",\"requestedCount\":"
            + approvedChallenges.size()
            + ",\"migratedCount\":"
            + migrated
            + "}");
  }
}
